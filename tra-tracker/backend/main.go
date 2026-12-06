package main

import (
	"bufio"
	"context"
	_ "embed"
	"log"
	"net/http"
	"os"
	"os/signal"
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
	f := &Fetcher{db: db, tdx: NewTDX(os.Getenv("TDX_CLIENT_ID"), os.Getenv("TDX_CLIENT_SECRET"))}
	go f.Run(ctx, interval)

	srv := &http.Server{Addr: ":" + getenv("PORT", "8900"), Handler: (&API{db: db}).Routes()}
	go func() {
		<-ctx.Done()
		srv.Shutdown(context.Background())
	}()
	log.Printf("API 啟動於 %s，每 %s 抓一次 TDX", srv.Addr, interval)
	if err := srv.ListenAndServe(); err != http.ErrServerClosed {
		log.Fatal(err)
	}
}
