package main

import (
	"bufio"
	"context"
	_ "embed"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"time"
	_ "time/tzdata"

	"github.com/jackc/pgx/v5/pgxpool"
)

//go:embed schema.sql
var schema string

func getenv(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

// 極簡 .env 載入（只補沒設定的變數）
func loadDotEnv(path string) {
	f, err := os.Open(path)
	if err != nil {
		return
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		k, v, ok := strings.Cut(line, "=")
		if ok && os.Getenv(strings.TrimSpace(k)) == "" {
			os.Setenv(strings.TrimSpace(k), strings.TrimSpace(v))
		}
	}
}

func main() {
	loadDotEnv(".env")
	loadDotEnv("../.env")

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()

	db, err := pgxpool.New(ctx, getenv("DATABASE_URL", "postgres://tra:tra@localhost:5436/tra"))
	if err != nil {
		log.Fatal(err)
	}
	defer db.Close()
	if _, err := db.Exec(ctx, schema); err != nil {
		log.Fatalf("建立資料表失敗（資料庫起來了嗎？docker compose up -d）: %v", err)
	}

	interval, err := time.ParseDuration(getenv("INTERVAL", "5m"))
	if err != nil {
		log.Fatal(err)
	}
	retain, err := strconv.Atoi(getenv("RETAIN_DAYS", "7"))
	if err != nil || retain < 1 {
		log.Fatal("RETAIN_DAYS 必須是 1 以上的整數")
	}
	f := &Fetcher{db: db, tdx: NewTDX(os.Getenv("TDX_CLIENT_ID"), os.Getenv("TDX_CLIENT_SECRET")), retainDays: retain}
	go f.Run(ctx, interval)

	// LISTEN_ADDR 正式環境建議設 127.0.0.1:8900，只讓同機的反向代理（Caddy）連進來
	addr := getenv("LISTEN_ADDR", ":"+getenv("PORT", "8900"))
	srv := &http.Server{
		Addr:              addr,
		Handler:           (&API{db: db}).Routes(),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       10 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
	}
	go func() {
		<-ctx.Done()
		srv.Shutdown(context.Background())
	}()
	log.Printf("API 啟動於 %s，每 %s 抓一次 TDX，保留 %d 天", srv.Addr, interval, retain)
	if err := srv.ListenAndServe(); err != http.ErrServerClosed {
		log.Fatal(err)
	}
}
