package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

const (
	tokenURL = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
	apiBase  = "https://tdx.transportdata.tw/api/basic"
)

type TDX struct {
	id, secret string
	hc         *http.Client

	mu    sync.Mutex
	token string
	exp   time.Time
}

func NewTDX(id, secret string) *TDX {
	return &TDX{id: id, secret: secret, hc: &http.Client{Timeout: 60 * time.Second}}
}

func (t *TDX) getToken(ctx context.Context) (string, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.token != "" && time.Now().Before(t.exp.Add(-time.Minute)) {
		return t.token, nil
	}
	if t.id == "" || t.secret == "" {
		return "", fmt.Errorf("未設定 TDX_CLIENT_ID / TDX_CLIENT_SECRET")
	}
	form := url.Values{
		"grant_type":    {"client_credentials"},
		"client_id":     {t.id},
		"client_secret": {t.secret},
	}
	req, _ := http.NewRequestWithContext(ctx, "POST", tokenURL, strings.NewReader(form.Encode()))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	resp, err := t.hc.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	if resp.StatusCode != 200 {
		return "", fmt.Errorf("取得 token 失敗 %d: %s", resp.StatusCode, body)
	}
	var tr struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int    `json:"expires_in"`
	}
	if err := json.Unmarshal(body, &tr); err != nil {
		return "", err
	}
	t.token = tr.AccessToken
	t.exp = time.Now().Add(time.Duration(tr.ExpiresIn) * time.Second)
	return t.token, nil
}

func (t *TDX) get(ctx context.Context, path string) ([]byte, error) {
	tok, err := t.getToken(ctx)
	if err != nil {
		return nil, err
	}
	req, _ := http.NewRequestWithContext(ctx, "GET", apiBase+path, nil)
	req.Header.Set("Authorization", "Bearer "+tok)
	req.Header.Set("Accept-Encoding", "identity")
	resp, err := t.hc.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(resp.Body)
	if resp.StatusCode != 200 {
		return nil, fmt.Errorf("GET %s -> %d: %.200s", path, resp.StatusCode, body)
	}
	return body, nil
}

// ---------- 今日時刻表 (v3) ----------

type zhName struct {
	Zh string `json:"Zh_tw"`
}

type Stop struct {
	Seq     int    `json:"seq"`
	Station string `json:"station"`
	Arr     string `json:"arr"`
	Dep     string `json:"dep"`
}

type Timetable struct {
	TrainNo      string
	TrainType    string
	StartStation string
	EndStation   string
	Stops        []Stop
}

func (t *TDX) TodayTimetable(ctx context.Context) ([]Timetable, error) {
	body, err := t.get(ctx, "/v3/Rail/TRA/DailyTrainTimetable/Today?$format=JSON")
	if err != nil {
		return nil, err
	}
	var r struct {
		TrainTimetables []struct {
			TrainInfo struct {
				TrainNo             string
				TrainTypeName       zhName
				StartingStationName zhName
				EndingStationName   zhName
			}
			StopTimes []struct {
				StopSequence  int
				StationName   zhName
				ArrivalTime   string
				DepartureTime string
			}
		}
	}
	if err := json.Unmarshal(body, &r); err != nil {
		return nil, fmt.Errorf("解析時刻表失敗: %w", err)
	}
	out := make([]Timetable, 0, len(r.TrainTimetables))
	for _, tt := range r.TrainTimetables {
		x := Timetable{
			TrainNo:      tt.TrainInfo.TrainNo,
			TrainType:    tt.TrainInfo.TrainTypeName.Zh,
			StartStation: tt.TrainInfo.StartingStationName.Zh,
			EndStation:   tt.TrainInfo.EndingStationName.Zh,
		}
		for _, s := range tt.StopTimes {
			x.Stops = append(x.Stops, Stop{s.StopSequence, s.StationName.Zh, s.ArrivalTime, s.DepartureTime})
		}
		out = append(out, x)
	}
	return out, nil
}

// ---------- 列車即時誤點 (v2) ----------

type Delay struct {
	TrainNo string
	Minutes int
}

func (t *TDX) LiveDelays(ctx context.Context) ([]Delay, error) {
	body, err := t.get(ctx, "/v2/Rail/TRA/LiveTrainDelay?$format=JSON")
	if err != nil {
		return nil, err
	}
	type item struct {
		TrainNo   string
		DelayTime int
	}
	var items []item
	if trimmed := strings.TrimSpace(string(body)); strings.HasPrefix(trimmed, "[") {
		err = json.Unmarshal(body, &items) // 舊格式：直接是陣列
	} else {
		var wrap struct{ LiveTrainDelays []item }
		err = json.Unmarshal(body, &wrap)
		items = wrap.LiveTrainDelays
	}
	if err != nil {
		return nil, fmt.Errorf("解析誤點資料失敗: %w", err)
	}
	out := make([]Delay, 0, len(items))
	for _, i := range items {
		out = append(out, Delay{i.TrainNo, i.DelayTime})
	}
	return out, nil
}

// ---------- 車站（縣市分組用）(v3) ----------

type StationInfo struct {
	ID, Name, County string
}

func (t *TDX) Stations(ctx context.Context) ([]StationInfo, error) {
	body, err := t.get(ctx, "/v3/Rail/TRA/Station?$format=JSON")
	if err != nil {
		return nil, err
	}
	type item struct {
		StationID      string
		StationName    zhName
		StationAddress string
	}
	var items []item
	if strings.HasPrefix(strings.TrimSpace(string(body)), "[") {
		err = json.Unmarshal(body, &items)
	} else {
		var wrap struct{ Stations []item }
		err = json.Unmarshal(body, &wrap)
		items = wrap.Stations
	}
	if err != nil {
		return nil, fmt.Errorf("解析車站資料失敗: %w", err)
	}
	out := make([]StationInfo, 0, len(items))
	for _, i := range items {
		out = append(out, StationInfo{i.StationID, i.StationName.Zh, countyOf(i.StationAddress)})
	}
	return out, nil
}

// countyOf 去掉郵遞區號後，取站址開頭的「○○市／縣」，台→臺；取不到回「其他」。
func countyOf(addr string) string {
	addr = strings.TrimLeft(strings.TrimSpace(addr), "0123456789") // 站址開頭是郵遞區號，如 "203001基隆市…"
	addr = strings.ReplaceAll(addr, "台", "臺")
	r := []rune(addr)
	if len(r) >= 3 && (r[2] == '市' || r[2] == '縣') {
		return string(r[:3])
	}
	return "其他"
}
