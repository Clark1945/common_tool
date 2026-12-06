package main

import (
	"context"
	"fmt"
	"log"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var tw *time.Location

func init() {
	tw, _ = time.LoadLocation("Asia/Taipei")
}

func today() string { return time.Now().In(tw).Format("2006-01-02") }

type Fetcher struct {
	db         *pgxpool.Pool
	tdx        *TDX
	retainDays int // 時刻表、誤點、抓取紀錄保留幾天
}

// Run 啟動後立刻抓一次，之後每 interval 抓一次。
func (f *Fetcher) Run(ctx context.Context, interval time.Duration) {
	f.tick(ctx)
	tk := time.NewTicker(interval)
	defer tk.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-tk.C:
			f.tick(ctx)
		}
	}
}

func (f *Fetcher) tick(ctx context.Context) {
	cctx, cancel := context.WithTimeout(ctx, 2*time.Minute)
	defer cancel()
	ttN, dN, err := f.fetch(cctx)
	msg := ""
	if err != nil {
		msg = err.Error()
		log.Printf("抓取失敗: %v", err)
	} else {
		log.Printf("抓取完成：時刻表 %d 班（本次新寫入）、誤點資料 %d 筆", ttN, dN)
	}
	f.cleanup(ctx)
	_, e := f.db.Exec(ctx, `INSERT INTO fetch_log(ok,timetable_n,delay_n,message) VALUES($1,$2,$3,$4)`,
		err == nil, ttN, dN, msg)
	if e != nil {
		log.Printf("寫 fetch_log 失敗: %v", e)
	}
}

func (f *Fetcher) fetch(ctx context.Context) (ttN, dN int, err error) {
	d := today()

	// 車站與縣市對照只在表是空的時候抓（失敗不影響主流程）
	var nSt int
	f.db.QueryRow(ctx, `SELECT count(*) FROM station`).Scan(&nSt)
	if nSt == 0 {
		if sts, e := f.tdx.Stations(ctx); e != nil {
			log.Printf("抓車站資料失敗（縣市分組暫不可用）: %v", e)
		} else {
			for _, s := range sts {
				f.db.Exec(ctx, `INSERT INTO station(name,station_id,county) VALUES($1,$2,$3) ON CONFLICT (name) DO NOTHING`,
					s.Name, s.ID, s.County)
			}
			log.Printf("車站資料 %d 筆", len(sts))
		}
	}

	// 今天的時刻表只抓一次（表是空的才抓）
	var have int
	if err = f.db.QueryRow(ctx, `SELECT count(*) FROM train_timetable WHERE train_date=$1`, d).Scan(&have); err != nil {
		return
	}
	if have == 0 {
		var tts []Timetable
		if tts, err = f.tdx.TodayTimetable(ctx); err != nil {
			return
		}
		if err = f.saveTimetable(ctx, d, tts); err != nil {
			return
		}
		ttN = len(tts)
	}

	delays, err := f.tdx.LiveDelays(ctx)
	if err != nil {
		return
	}
	now := time.Now()
	b := &pgx.Batch{}
	for _, x := range delays {
		b.Queue(`INSERT INTO train_delay(train_date,train_no,delay_min,fetched_at) VALUES($1,$2,$3,$4)
			ON CONFLICT (train_date,train_no) DO UPDATE SET delay_min=EXCLUDED.delay_min, fetched_at=EXCLUDED.fetched_at`,
			d, x.TrainNo, x.Minutes, now)
	}
	br := f.db.SendBatch(ctx, b)
	for range delays {
		if _, err = br.Exec(); err != nil {
			br.Close()
			return
		}
	}
	err = br.Close()
	dN = len(delays)
	return
}

func (f *Fetcher) saveTimetable(ctx context.Context, d string, tts []Timetable) error {
	tx, err := f.db.Begin(ctx)
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx)
	b := &pgx.Batch{}
	for _, t := range tts {
		dep := ""
		if len(t.Stops) > 0 {
			dep = t.Stops[0].Dep
			if dep == "" {
				dep = t.Stops[0].Arr
			}
			if len(dep) > 5 {
				dep = dep[:5]
			}
		}
		b.Queue(`INSERT INTO train_timetable(train_date,train_no,train_type,start_station,end_station,depart_time,stops)
			VALUES($1,$2,$3,$4,$5,$6,$7) ON CONFLICT DO NOTHING`,
			d, t.TrainNo, t.TrainType, t.StartStation, t.EndStation, dep, t.Stops)
	}
	br := tx.SendBatch(ctx, b)
	for range tts {
		if _, err := br.Exec(); err != nil {
			br.Close()
			return fmt.Errorf("寫入時刻表: %w", err)
		}
	}
	if err := br.Close(); err != nil {
		return err
	}
	return tx.Commit(ctx)
}

// cleanup 刪掉超過保留天數的舊資料（每次抓取後執行，刪不到東西時幾乎沒成本）。
func (f *Fetcher) cleanup(ctx context.Context) {
	cutoff := time.Now().In(tw).AddDate(0, 0, -f.retainDays).Format("2006-01-02")
	var n int64
	for _, q := range []string{
		`DELETE FROM train_delay WHERE train_date < $1`,
		`DELETE FROM train_timetable WHERE train_date < $1`,
	} {
		if tag, err := f.db.Exec(ctx, q, cutoff); err != nil {
			log.Printf("清理舊資料失敗: %v", err)
			return
		} else {
			n += tag.RowsAffected()
		}
	}
	if tag, err := f.db.Exec(ctx, `DELETE FROM fetch_log WHERE fetched_at < $1::date`, cutoff); err == nil {
		n += tag.RowsAffected()
	}
	if n > 0 {
		log.Printf("清理 %s 之前的舊資料 %d 筆", cutoff, n)
	}
}
