package main

import (
	"compress/gzip"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"sort"
	"strconv"
	"strings"
	"sync"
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
	return guardMiddleware(limitMiddleware(gzipMiddleware(mux)))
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

type trainPage struct {
	Items []trainRow `json:"items"`
	Total int        `json:"total"`
	Page  int        `json:"page"`
	Size  int        `json:"size"`
}

// GET /api/trains?q=臺北&delayed=1&page=1&size=10
// q 可以是車次、起訖站或任一停靠站名稱
func (a *API) list(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if len([]rune(q)) > 30 {
		writeJSON(w, 400, map[string]string{"error": "關鍵字太長"})
		return
	}
	onlyDelayed := r.URL.Query().Get("delayed") == "1"
	size := intParam(r, "size", defaultPageSize, 1, 50)
	page := intParam(r, "page", 1, 1, 100000)

	const from = `
		FROM train_timetable t
		LEFT JOIN train_delay d ON d.train_date=t.train_date AND d.train_no=t.train_no
		WHERE t.train_date=$1
		  AND ($2='' OR t.train_no=$2 OR t.start_station ILIKE '%'||$2||'%'
		       OR t.end_station ILIKE '%'||$2||'%' OR t.stops::text ILIKE '%'||$2||'%')
		  AND (NOT $3 OR d.delay_min > 0)`

	var total int
	if err := a.db.QueryRow(r.Context(), `SELECT count(*) `+from, today(), q, onlyDelayed).Scan(&total); err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	if last := (total + size - 1) / size; last > 0 && page > last { // 資料變少時，落在最後一頁
		page = last
	}
	rows, err := a.db.Query(r.Context(), `
		SELECT t.train_no, t.train_type, t.start_station, t.end_station, t.depart_time, d.delay_min, d.fetched_at `+from+`
		ORDER BY t.depart_time, t.train_no
		LIMIT $4 OFFSET $5`, today(), q, onlyDelayed, size, (page-1)*size)
	if err != nil {
		writeJSON(w, 500, map[string]string{"error": err.Error()})
		return
	}
	defer rows.Close()
	out := trainPage{Items: []trainRow{}, Total: total, Page: page, Size: size}
	for rows.Next() {
		var t trainRow
		if err := rows.Scan(&t.TrainNo, &t.TrainType, &t.StartStation, &t.EndStation, &t.DepartTime, &t.DelayMin, &t.FetchedAt); err != nil {
			writeJSON(w, 500, map[string]string{"error": err.Error()})
			return
		}
		out.Items = append(out.Items, t)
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

// ---------- gzip ----------

var gzPool = sync.Pool{New: func() any { return gzip.NewWriter(io.Discard) }}

type gzipWriter struct {
	http.ResponseWriter
	zw *gzip.Writer
}

func (g *gzipWriter) Write(b []byte) (int, error) { return g.zw.Write(b) }

// gzipMiddleware 對客戶端有送 Accept-Encoding: gzip 的請求壓縮回應。
func gzipMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.Contains(r.Header.Get("Accept-Encoding"), "gzip") {
			next.ServeHTTP(w, r)
			return
		}
		zw := gzPool.Get().(*gzip.Writer)
		zw.Reset(w)
		defer func() { zw.Close(); gzPool.Put(zw) }()
		w.Header().Set("Content-Encoding", "gzip")
		w.Header().Add("Vary", "Accept-Encoding")
		w.Header().Del("Content-Length")
		next.ServeHTTP(&gzipWriter{ResponseWriter: w, zw: zw}, r)
	})
}

// ---------- 分頁 ----------

const defaultPageSize = 10

func intParam(r *http.Request, key string, def, min, max int) int {
	n, err := strconv.Atoi(r.URL.Query().Get(key))
	if err != nil || n < min {
		return def
	}
	if n > max {
		return max
	}
	return n
}

// ---------- 每個 IP 的簡易限流 ----------

const (
	rateLimit  = 120 // 每個視窗最多幾次請求
	rateWindow = time.Minute
)

type ipCount struct {
	n     int
	reset time.Time
}

var (
	rateMu   sync.Mutex
	rateByIP = map[string]*ipCount{}
)

// clientIP 在 Caddy 後面時取 X-Forwarded-For 的第一個位址；後端請只綁 127.0.0.1，避免被偽造。
func clientIP(r *http.Request) string {
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
		return strings.TrimSpace(strings.Split(xff, ",")[0])
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func limitMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ip, now := clientIP(r), time.Now()
		rateMu.Lock()
		c := rateByIP[ip]
		if c == nil || now.After(c.reset) {
			if len(rateByIP) > 10000 { // 避免表無限長大
				rateByIP = map[string]*ipCount{}
			}
			c = &ipCount{reset: now.Add(rateWindow)}
			rateByIP[ip] = c
		}
		c.n++
		over := c.n > rateLimit
		rateMu.Unlock()
		if over {
			w.Header().Set("Retry-After", "60")
			writeJSON(w, http.StatusTooManyRequests, map[string]string{"error": "請求太頻繁，請稍後再試"})
			return
		}
		next.ServeHTTP(w, r)
	})
}

// ---------- 只允許本站前端的瀏覽器請求 ----------
//
// 這擋得住「別的網站」從使用者的瀏覽器呼叫 API，以及不帶瀏覽器標頭的腳本（STRICT 模式）；
// 擋不住刻意偽造標頭的人（curl -H 就能偽造）。真正的存取控制要靠登入、Caddy basic auth 或 IP 白名單。

var (
	allowedOrigins = splitCSV(os.Getenv("ALLOWED_ORIGINS")) // 額外允許的來源，例如 https://tra.example.com
	strictBrowser  = os.Getenv("STRICT_BROWSER_ONLY") == "1"
)

func splitCSV(s string) []string {
	var out []string
	for _, v := range strings.Split(s, ",") {
		if v = strings.TrimSpace(v); v != "" {
			out = append(out, strings.TrimRight(v, "/"))
		}
	}
	return out
}

func originAllowed(origin, host string) bool {
	for _, o := range allowedOrigins {
		if o == origin {
			return true
		}
	}
	u, err := url.Parse(origin)
	return err == nil && u.Host == host // 與本站同網域
}

func guardMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		deny := func(msg string) { writeJSON(w, http.StatusForbidden, map[string]string{"error": msg}) }
		site := r.Header.Get("Sec-Fetch-Site") // 瀏覽器自動帶：same-origin / same-site / cross-site / none
		if origin := r.Header.Get("Origin"); origin != "" && !originAllowed(origin, r.Host) {
			deny("不允許的來源")
			return
		}
		if site == "cross-site" && !originAllowed(r.Header.Get("Origin"), r.Host) {
			deny("不允許跨站請求")
			return
		}
		if strictBrowser && site == "" {
			deny("只接受來自網頁的請求")
			return
		}
		next.ServeHTTP(w, r)
	})
}
