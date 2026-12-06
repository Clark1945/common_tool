package main

import (
	"encoding/json"
	"net/http"
	"sort"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

type API struct{ db *pgxpool.Pool }

func (a *API) Routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/trains", a.list)
	mux.HandleFunc("GET /api/trains/{no}", a.detail)
	mux.HandleFunc("GET /api/status", a.status)
	mux.HandleFunc("GET /api/stations", a.stations)
	mux.HandleFunc("GET /api/trip", a.trip)
	return mux
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(v)
}

type trainRow struct {
	TrainNo      string     `json:"trainNo"`
	TrainType    string     `json:"trainType"`
	StartStation string     `json:"startStation"`
	EndStation   string     `json:"endStation"`
	DepartTime   string     `json:"departTime"`
	DelayMin     *int       `json:"delayMin"` // null = 沒有即時資料（未發車或查無）
	FetchedAt    *time.Time `json:"fetchedAt"`
	Stops        []Stop     `json:"stops,omitempty"`
}

// GET /api/trains?q=臺北&delayed=1
// q 可以是車次、起訖站或任一停靠站名稱
func (a *API) list(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query().Get("q")
	onlyDelayed := r.URL.Query().Get("delayed") == "1"
	rows, err := a.db.Query(r.Context(), `
		SELECT t.train_no, t.train_type, t.start_station, t.end_station, t.depart_time, d.delay_min, d.fetched_at
		FROM train_timetable t
		LEFT JOIN train_delay d ON d.train_date=t.train_date AND d.train_no=t.train_no
		WHERE t.train_date=$1
		  AND ($2='' OR t.train_no=$2 OR t.start_station ILIKE '%'||$2||'%'
		       OR t.end_station ILIKE '%'||$2||'%' OR t.stops::text ILIKE '%'||$2||'%')
		  AND (NOT $3 OR d.delay_min > 0)
		ORDER BY t.depart_time, t.train_no
		LIMIT 300`, today(), q, onlyDelayed)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := []trainRow{}
	for rows.Next() {
		var t trainRow
		if err := rows.Scan(&t.TrainNo, &t.TrainType, &t.StartStation, &t.EndStation, &t.DepartTime, &t.DelayMin, &t.FetchedAt); err != nil {
			writeJSON(w, 500, map[string]string{"error": err.Error()})
			return
		}
		out = append(out, t)
	}
	writeJSON(w, 200, out)
}

func (a *API) detail(w http.ResponseWriter, r *http.Request) {
	var t trainRow
	err := a.db.QueryRow(r.Context(), `
		SELECT t.train_no, t.train_type, t.start_station, t.end_station, t.depart_time, t.stops, d.delay_min, d.fetched_at
		FROM train_timetable t
		LEFT JOIN train_delay d ON d.train_date=t.train_date AND d.train_no=t.train_no
		WHERE t.train_date=$1 AND t.train_no=$2`, today(), r.PathValue("no")).
		Scan(&t.TrainNo, &t.TrainType, &t.StartStation, &t.EndStation, &t.DepartTime, &t.Stops, &t.DelayMin, &t.FetchedAt)
	if err == pgx.ErrNoRows {
		writeJSON(w, 404, map[string]string{"error": "查無此車次"})
		return
	} else if err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	writeJSON(w, 200, t)
}

func (a *API) status(w http.ResponseWriter, r *http.Request) {
	var s struct {
		FetchedAt  *time.Time `json:"fetchedAt"`
		OK         *bool      `json:"ok"`
		Message    string     `json:"message"`
		Trains     int        `json:"trains"`
		Delayed    int        `json:"delayed"`
		WithLive   int        `json:"withLive"`
		ServerDate string     `json:"date"`
	}
	s.ServerDate = today()
	a.db.QueryRow(r.Context(), `SELECT fetched_at, ok, message FROM fetch_log ORDER BY id DESC LIMIT 1`).
		Scan(&s.FetchedAt, &s.OK, &s.Message)
	a.db.QueryRow(r.Context(), `SELECT count(*) FROM train_timetable WHERE train_date=$1`, s.ServerDate).Scan(&s.Trains)
	a.db.QueryRow(r.Context(), `SELECT count(*), count(*) FILTER (WHERE delay_min>0) FROM train_delay WHERE train_date=$1`,
		s.ServerDate).Scan(&s.WithLive, &s.Delayed)
	writeJSON(w, 200, s)
}

// 縣市由北到南的顯示順序；沒列到的接在後面
var countyOrder = []string{"基隆市", "臺北市", "新北市", "桃園市", "新竹市", "新竹縣", "苗栗縣", "臺中市", "彰化縣",
	"南投縣", "雲林縣", "嘉義市", "嘉義縣", "臺南市", "高雄市", "屏東縣", "宜蘭縣", "花蓮縣", "臺東縣"}

type countyGroup struct {
	County   string   `json:"county"`
	Stations []string `json:"stations"`
}

// 今日有停靠的車站，依縣市分組；站址對不到縣市的歸「其他」
func (a *API) stations(w http.ResponseWriter, r *http.Request) {
	rows, err := a.db.Query(r.Context(), `
		SELECT COALESCE(st.county,'其他'), n.name
		FROM (SELECT DISTINCT s->>'station' AS name FROM train_timetable t, jsonb_array_elements(t.stops) s
		      WHERE t.train_date=$1) n
		LEFT JOIN station st ON st.name=n.name
		ORDER BY COALESCE(st.station_id,'~'), n.name`, today())
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	defer rows.Close()
	by := map[string][]string{}
	for rows.Next() {
		var c, n string
		rows.Scan(&c, &n)
		by[c] = append(by[c], n)
	}
	out := []countyGroup{}
	for _, c := range countyOrder {
		if v, ok := by[c]; ok {
			out = append(out, countyGroup{c, v})
			delete(by, c)
		}
	}
	rest := make([]string, 0, len(by))
	for c := range by {
		rest = append(rest, c)
	}
	sort.Slice(rest, func(i, j int) bool { // 「其他」排最後
		if (rest[i] == "其他") != (rest[j] == "其他") {
			return rest[j] == "其他"
		}
		return rest[i] < rest[j]
	})
	for _, c := range rest {
		out = append(out, countyGroup{c, by[c]})
	}
	writeJSON(w, 200, out)
}

type tripRow struct {
	TrainNo   string     `json:"trainNo"`
	TrainType string     `json:"trainType"`
	Dep       string     `json:"dep"` // 起站發車
	Arr       string     `json:"arr"` // 訖站到達
	DelayMin  *int       `json:"delayMin"`
	FetchedAt *time.Time `json:"fetchedAt"`
}

// GET /api/trip?from=臺北&to=臺中&after=14:30
// 找今天「先停 from、後停 to」且 from 發車時間 >= after 的車次
func (a *API) trip(w http.ResponseWriter, r *http.Request) {
	from, to, after := r.URL.Query().Get("from"), r.URL.Query().Get("to"), r.URL.Query().Get("after")
	if from == "" || to == "" || from == to {
		writeJSON(w, 400, map[string]string{"error": "請選擇不同的起站與訖站"})
		return
	}
	if len(after) != 5 {
		after = "00:00"
	}
	rows, err := a.db.Query(r.Context(), `
		SELECT t.train_no, t.train_type, left(f.dep,5), left(e.arr,5), d.delay_min, d.fetched_at
		FROM train_timetable t
		CROSS JOIN LATERAL (SELECT * FROM jsonb_to_recordset(t.stops) AS x(seq int, station text, arr text, dep text) WHERE station=$2) f
		CROSS JOIN LATERAL (SELECT * FROM jsonb_to_recordset(t.stops) AS x(seq int, station text, arr text, dep text) WHERE station=$3) e
		LEFT JOIN train_delay d ON d.train_date=t.train_date AND d.train_no=t.train_no
		WHERE t.train_date=$1 AND f.seq < e.seq AND left(f.dep,5) >= $4
		ORDER BY f.dep, t.train_no LIMIT 200`, today(), from, to, after)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := []tripRow{}
	for rows.Next() {
		var t tripRow
		if err := rows.Scan(&t.TrainNo, &t.TrainType, &t.Dep, &t.Arr, &t.DelayMin, &t.FetchedAt); err != nil {
			writeJSON(w, 500, map[string]string{"error": err.Error()})
			return
		}
		out = append(out, t)
	}
	writeJSON(w, 200, out)
}
