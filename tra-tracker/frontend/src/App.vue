<script setup>
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import StationPicker from './StationPicker.vue'
import Pager from './Pager.vue'

/* ---------- 全部車次 ---------- */
const q = ref('')
const onlyDelayed = ref(false)
const PAGE_SIZE = 10
const trains = ref([])
const trainTotal = ref(0)
const trainPage = ref(1)
const status = ref(null)
const error = ref('')
const open = ref(null)
const detail = ref(null)
let timer, debounce

/* ---------- 起訖站查詢 ---------- */
const groups = ref([]) // [{county, stations:[]}]
const from = ref('')
const to = ref('')
const nowD = new Date()
const after = ref(String(nowD.getHours()).padStart(2, '0') + ':' + String(nowD.getMinutes()).padStart(2, '0'))
const trip = ref(null) // null = 還沒查
const tripErr = ref('')
const tripPage = ref(1)
const tripRows = computed(() => (trip.value ?? []).slice((tripPage.value - 1) * PAGE_SIZE, tripPage.value * PAGE_SIZE))
const searchId = ref(0) // 每次查詢遞增，讓結果列重播進場動畫

async function getJSON(url) {
  const r = await fetch(url)
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || r.status)
  return r.json()
}

async function searchTrip(replay = true) {
  tripErr.value = ''
  if (!from.value || !to.value) { tripErr.value = '請先選好起站與訖站'; return }
  try {
    const p = new URLSearchParams({ from: from.value, to: to.value, after: after.value })
    trip.value = await getJSON('/api/trip?' + p)
    if (replay) { searchId.value++; tripPage.value = 1 }
    else tripPage.value = Math.min(tripPage.value, Math.max(1, Math.ceil(trip.value.length / PAGE_SIZE)))
  } catch (e) { tripErr.value = e.message; trip.value = null }
}
function swap() {
  ;[from.value, to.value] = [to.value, from.value]
  if (trip.value) searchTrip()
}

async function load() {
  try {
    const p = new URLSearchParams({ q: q.value.trim(), delayed: onlyDelayed.value ? '1' : '0', page: trainPage.value, size: PAGE_SIZE })
    const [res, st] = await Promise.all([getJSON('/api/trains?' + p), getJSON('/api/status')])
    trains.value = res.items
    trainTotal.value = res.total
    trainPage.value = res.page // 伺服器會把超出範圍的頁數拉回最後一頁
    status.value = st
    error.value = ''
    if (trip.value) searchTrip(false)
    if (open.value) detail.value = await getJSON('/api/trains/' + open.value).catch(() => null)
  } catch (e) {
    error.value = '無法連線到後端：' + e.message
  }
}

async function toggle(no) {
  if (open.value === no) { open.value = null; detail.value = null; return }
  open.value = no
  detail.value = await getJSON('/api/trains/' + no).catch(() => null)
}

/* ---------- 顯示用的小工具 ---------- */
const shortType = (t) => (t || '').split('(')[0].trim()
const toMin = (hhmm) => { const [h, m] = hhmm.split(':').map(Number); return h * 60 + m }
const fmtMin = (n) => { n = ((n % 1440) + 1440) % 1440; return String(Math.floor(n / 60)).padStart(2, '0') + ':' + String(n % 60).padStart(2, '0') }
const plus = (hhmm, n) => fmtMin(toMin(hhmm) + n)
function duration(dep, arr) {
  let d = toMin(arr) - toMin(dep)
  if (d < 0) d += 1440
  const h = Math.floor(d / 60), m = d % 60
  return h ? (m ? `${h} 小時 ${m} 分` : `${h} 小時`) : `${m} 分`
}
function st(t) {
  if (t.delayMin == null) return { cls: 'ok', label: '準點', tip: 'TDX 目前沒有這班車的即時資料（通常是還沒發車），依時刻表顯示為準點' }
  if (t.delayMin === 0) return { cls: 'ok', label: '準點' }
  return { cls: t.delayMin >= 6 ? 'late' : 'slight', label: `誤點 ${t.delayMin} 分` }
}
const fmtTime = (s) => (s ? new Date(s).toLocaleTimeString('zh-TW', { hour12: false, hour: '2-digit', minute: '2-digit' }) : '—')

watch([q, onlyDelayed], () => { trainPage.value = 1; open.value = null; detail.value = null; clearTimeout(debounce); debounce = setTimeout(load, 250) })
function goTrainPage(n) { trainPage.value = n; open.value = null; detail.value = null; load() }
onMounted(() => {
  getJSON('/api/stations').then((v) => (groups.value = v)).catch(() => {})
  load()
  timer = setInterval(load, 60_000)
})
onUnmounted(() => { clearInterval(timer); clearTimeout(debounce) })
</script>

<template>
  <div class="page">
    <!-- 站牌風格的頂部：路線選擇 -->
    <header class="board">
      <div class="wrap">
        <div class="top">
          <h1>台鐵時刻與誤點</h1>
          <dl v-if="status" class="stats">
            <div><dt>最後更新</dt><dd><i class="live" :class="{ bad: status.ok === false }"></i>{{ fmtTime(status.fetchedAt) }}</dd></div>
            <div><dt>今日班次</dt><dd>{{ status.trains }}</dd></div>
            <div><dt>目前誤點</dt><dd class="warn">{{ status.delayed }}</dd></div>
          </dl>
        </div>

        <form class="route" @submit.prevent="searchTrip()">
          <StationPicker v-model="from" :groups="groups" label="出發" />
          <button type="button" class="swap" @click="swap" aria-label="對調起訖站">
            <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M7 4 3 8l4 4M3 8h14M17 20l4-4-4-4M21 16H7"/></svg>
          </button>
          <StationPicker v-model="to" :groups="groups" label="抵達" align="right" />
          <label class="when"><span>此時間之後</span><input type="time" v-model="after" /></label>
          <button type="submit" class="search">查詢班次</button>
        </form>
        <p v-if="tripErr" class="tripErr" role="alert">{{ tripErr }}</p>
      </div>
    </header>

    <main class="wrap">
      <p v-if="error" class="banner err" role="alert">{{ error }}</p>
      <p v-else-if="status && status.ok === false" class="banner err">最近一次向 TDX 抓取失敗：{{ status.message }}</p>

      <!-- 起訖站結果 -->
      <section v-if="trip" class="card results" aria-live="polite">
        <div class="cardHead">
          <h2>{{ from }} <span class="arrow">→</span> {{ to }}</h2>
          <span class="count">{{ after }} 之後共 {{ trip.length }} 班</span>
        </div>

        <ul v-if="trip.length" class="list" :key="searchId">
          <li v-for="(t, i) in tripRows" :key="t.trainNo" class="trip" :style="{ '--i': Math.min(i, 10) }">
            <div class="clock">
              <strong>{{ t.dep }}</strong>
              <small v-if="t.delayMin > 0" class="eta">預計 {{ plus(t.dep, t.delayMin) }}</small>
            </div>
            <div class="span" aria-hidden="true">
              <span>{{ duration(t.dep, t.arr) }}</span>
              <div class="rail"><i></i><b></b><i></i></div>
            </div>
            <div class="clock">
              <strong>{{ t.arr }}</strong>
              <small v-if="t.delayMin > 0" class="eta">預計 {{ plus(t.arr, t.delayMin) }}</small>
            </div>
            <div class="who">
              <span class="no">{{ t.trainNo }}</span>
              <span class="type" :title="t.trainType">{{ shortType(t.trainType) }}</span>
            </div>
            <span class="st" :class="st(t).cls" :title="st(t).tip"><i></i>{{ st(t).label }}</span>
          </li>
        </ul>
        <Pager v-if="trip.length" v-model:page="tripPage" :total="trip.length" :size="PAGE_SIZE" />
        <p v-else class="empty">{{ after }} 之後沒有從 {{ from }} 直達 {{ to }} 的班次。調早一點的時間再試一次。</p>
      </section>
      <section v-else class="card hintCard">
        <p>選好起站、訖站與時間，按「查詢班次」就會列出之後的直達車次與即時誤點。</p>
      </section>

      <!-- 全部車次 -->
      <section class="all">
        <div class="allHead">
          <h2>全部車次</h2>
          <div class="filters">
            <label class="search-box">
              <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>
              <input v-model="q" placeholder="車次或站名，例如 123、花蓮" />
            </label>
            <label class="switch"><input type="checkbox" v-model="onlyDelayed" /><span class="track"></span>只看誤點</label>
          </div>
        </div>

        <div class="card">
          <p v-if="status && !status.trains" class="empty">時刻表還沒有資料。確認 .env 已填入 TDX 金鑰，後端啟動後會立刻抓一次。</p>
          <p v-else-if="status && !trainTotal" class="empty">沒有符合的車次。換個關鍵字，或取消「只看誤點」。</p>
          <ul v-else class="list">
            <template v-for="t in trains" :key="t.trainNo">
              <li class="row" tabindex="0" role="button" :aria-expanded="open === t.trainNo"
                  @click="toggle(t.trainNo)" @keydown.enter.prevent="toggle(t.trainNo)" @keydown.space.prevent="toggle(t.trainNo)">
                <strong class="dep">{{ t.departTime }}</strong>
                <div class="who">
                  <span class="no">{{ t.trainNo }}</span>
                  <span class="type" :title="t.trainType">{{ shortType(t.trainType) }}</span>
                </div>
                <span class="line">{{ t.startStation }}<em>→</em>{{ t.endStation }}</span>
                <span class="st" :class="st(t).cls" :title="st(t).tip"><i></i>{{ st(t).label }}</span>
              </li>
              <li v-if="open === t.trainNo && detail" class="stops">
                <ol>
                  <li v-for="s in detail.stops" :key="s.seq"><b>{{ (s.dep || s.arr || '').slice(0, 5) }}</b>{{ s.station }}</li>
                </ol>
              </li>
            </template>
          </ul>
          <Pager :page="trainPage" :total="trainTotal" :size="PAGE_SIZE" @update:page="goTrainPage" />
        </div>
      </section>
    </main>
  </div>
</template>

<style>
:root {
  --ink: #0e2347;
  --ink-2: #183466;
  --paper: #f3f5f9;
  --card: #fff;
  --line: #e4e9f1;
  --text: #15223a;
  --muted: #64718a;
  --signal: #ffc83d;
  --ok: #148a58;       --ok-bg: #e2f5ec;
  --slight: #9a6200;   --slight-bg: #fff1d1;
  --late: #c3321f;     --late-bg: #fde5e0;
  --na: #6b7689;       --na-bg: #edf0f5;
  --num: "Plus Jakarta Sans", "Noto Sans TC", system-ui, sans-serif;
}
* { box-sizing: border-box; }
body { margin: 0; background: var(--paper); color: var(--text); font: 15px/1.5 "Noto Sans TC", system-ui, sans-serif; -webkit-font-smoothing: antialiased; }
button, select, input { font: inherit; color: inherit; }
:focus-visible { outline: 3px solid var(--signal); outline-offset: 2px; }
.wrap { max-width: 980px; margin: 0 auto; padding: 0 20px; }

/* ===== 頂部站牌 ===== */
.board { background: linear-gradient(180deg, var(--ink) 0%, var(--ink-2) 100%); color: #fff; padding: 22px 0 64px; }
.top { display: flex; justify-content: space-between; align-items: flex-end; gap: 16px; flex-wrap: wrap; margin-bottom: 28px; }
h1 { margin: 0; font-size: 22px; font-weight: 700; letter-spacing: .02em; }
.stats { display: flex; gap: 28px; margin: 0; }
.stats div { display: flex; flex-direction: column-reverse; }
.stats dt { font-size: 12px; color: #9fb2d6; }
.stats dd { margin: 0; font: 800 20px/1.2 var(--num); font-variant-numeric: tabular-nums; display: flex; align-items: center; gap: 8px; }
.stats .warn { color: var(--signal); }
.live { width: 8px; height: 8px; border-radius: 50%; background: #3ddc97; box-shadow: 0 0 0 4px rgba(61, 220, 151, .2); }
.live.bad { background: #ff6b57; box-shadow: 0 0 0 4px rgba(255, 107, 87, .25); }

.route { display: flex; gap: 10px; align-items: center; }
.swap { flex: none; width: 44px; height: 44px; border-radius: 50%; border: 1px solid rgba(255, 255, 255, .3); background: rgba(255, 255, 255, .08); color: #fff; display: grid; place-items: center; cursor: pointer; transition: background .15s, transform .25s; }
.swap:hover { background: rgba(255, 255, 255, .18); transform: rotate(180deg); }
.when { flex: none; min-width: 156px; height: 68px; display: flex; flex-direction: column; justify-content: center; gap: 2px; padding: 8px 14px; border-radius: 12px; border: 1px solid rgba(255, 255, 255, .22); background: rgba(255, 255, 255, .08); font-size: 12px; color: #9fb2d6; }
.when:focus-within { border-color: var(--signal); }
.when input { color-scheme: dark; background: transparent; border: 0; outline: 0; padding: 0; font: 700 20px/1.2 var(--num); color: #fff; width: 100%; }
.search { flex: none; height: 68px; background: var(--signal); color: var(--ink); border: 0; border-radius: 12px; padding: 0 26px; font-weight: 700; font-size: 16px; cursor: pointer; transition: filter .15s, transform .1s; }
.search:hover { filter: brightness(1.06); }
.search:active { transform: translateY(1px); }
.tripErr { margin: 12px 0 0; color: #ffb4a8; }

/* ===== 內容 ===== */
main { margin-top: -40px; padding-bottom: 72px; }
.card { background: var(--card); border-radius: 16px; box-shadow: 0 1px 2px rgba(14, 35, 71, .06), 0 12px 32px -12px rgba(14, 35, 71, .18); overflow: hidden; }
.banner { margin: 0 0 14px; padding: 12px 16px; border-radius: 12px; }
.banner.err { background: var(--late-bg); color: var(--late); }
.cardHead { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; padding: 18px 22px 12px; }
.cardHead h2 { margin: 0; font-size: 19px; }
.arrow { color: var(--muted); margin: 0 4px; }
.count { color: var(--muted); font-size: 14px; }
.hintCard p, .empty { margin: 0; padding: 22px; color: var(--muted); }
.list { list-style: none; margin: 0; padding: 0; }

/* 班次列（起訖站） */
.trip { display: grid; grid-template-columns: 92px minmax(90px, 1fr) 92px 150px 112px; align-items: center; gap: 12px; padding: 14px 22px; border-top: 1px solid var(--line); animation: rise .35s ease both; animation-delay: calc(var(--i) * 40ms); }
@keyframes rise { from { opacity: 0; transform: translateY(8px); } }
.clock { display: flex; flex-direction: column; line-height: 1.15; }
.clock strong { font: 800 24px/1.1 var(--num); font-variant-numeric: tabular-nums; letter-spacing: -.01em; }
.eta { color: var(--late); font-size: 12px; font-weight: 500; margin-top: 2px; }
.span { display: flex; flex-direction: column; align-items: center; gap: 4px; color: var(--muted); font-size: 12px; }
.rail { width: 100%; display: flex; align-items: center; }
.rail i { width: 7px; height: 7px; border-radius: 50%; border: 2px solid #b6c2d6; background: #fff; flex: none; }
.rail b { flex: 1; height: 2px; background: linear-gradient(90deg, #b6c2d6, #b6c2d6); }
.who { display: flex; align-items: baseline; gap: 10px; min-width: 0; }
.no { font: 800 16px var(--num); font-variant-numeric: tabular-nums; }
.type { color: var(--muted); font-size: 14px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

/* 狀態 */
.st { display: inline-flex; align-items: center; gap: 7px; justify-self: end; padding: 5px 12px 5px 10px; border-radius: 999px; font-size: 13px; font-weight: 700; white-space: nowrap; }
.st i { width: 8px; height: 8px; border-radius: 50%; background: currentColor; }
.st.ok { background: var(--ok-bg); color: var(--ok); }
.st.slight { background: var(--slight-bg); color: var(--slight); }
.st.late { background: var(--late-bg); color: var(--late); }
.st.na { background: transparent; color: var(--na); font-weight: 500; border: 1px dashed #c3ccda; }
.st.na i { background: transparent; border: 2px solid #b0bacb; }

/* 全部車次 */
.all { margin-top: 36px; }
.allHead { display: flex; justify-content: space-between; align-items: center; gap: 14px; flex-wrap: wrap; margin-bottom: 12px; }
.allHead h2 { margin: 0; font-size: 19px; }
.filters { display: flex; gap: 18px; align-items: center; flex-wrap: wrap; }
.search-box { display: flex; align-items: center; gap: 8px; background: #fff; border: 1px solid var(--line); border-radius: 12px; padding: 0 14px; color: var(--muted); min-width: 260px; }
.search-box:focus-within { border-color: var(--ink-2); box-shadow: 0 0 0 3px rgba(24, 52, 102, .12); }
.search-box input { border: 0; outline: 0; padding: 10px 0; width: 100%; background: transparent; }
.switch { display: inline-flex; align-items: center; gap: 10px; cursor: pointer; user-select: none; }
.switch input { position: absolute; opacity: 0; }
.track { width: 40px; height: 24px; border-radius: 999px; background: #c9d2e0; position: relative; transition: background .2s; }
.track::after { content: ""; position: absolute; top: 3px; left: 3px; width: 18px; height: 18px; border-radius: 50%; background: #fff; box-shadow: 0 1px 3px rgba(0, 0, 0, .25); transition: transform .2s; }
.switch input:checked + .track { background: var(--late); }
.switch input:checked + .track::after { transform: translateX(16px); }
.switch input:focus-visible + .track { outline: 3px solid var(--signal); outline-offset: 2px; }

.row { display: grid; grid-template-columns: 70px 150px 1fr 112px; align-items: center; gap: 12px; padding: 12px 22px; border-top: 1px solid var(--line); cursor: pointer; transition: background .12s; }
.list > .row:first-child { border-top: 0; }
.row:hover { background: #f6f8fc; }
.row[aria-expanded="true"] { background: #f1f5fc; }
.dep { font: 800 18px var(--num); font-variant-numeric: tabular-nums; }
.line em { font-style: normal; color: var(--muted); margin: 0 8px; }
.stops { background: #f1f5fc; padding: 4px 22px 18px; }
.stops ol { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 8px 6px; }
.stops li { background: #fff; border: 1px solid var(--line); border-radius: 8px; padding: 4px 10px; font-size: 14px; }
.stops li b { font: 700 12px var(--num); font-variant-numeric: tabular-nums; color: var(--muted); margin-right: 8px; }

/* ===== 手機 ===== */
@media (max-width: 720px) {
  .route { flex-wrap: wrap; }
  .swap { order: 0; transform: rotate(90deg); margin: -2px auto; }
  .swap:hover { transform: rotate(270deg); }
  .when { flex: 1; }
  .when input { width: 100%; }
  .search { flex: 1; }
  .trip { grid-template-columns: auto 1fr auto; grid-template-areas: "a b c" "d d e"; row-gap: 10px; }
  .trip > :nth-child(1) { grid-area: a; }
  .trip > :nth-child(2) { grid-area: b; }
  .trip > :nth-child(3) { grid-area: c; text-align: right; align-items: flex-end; }
  .trip > :nth-child(4) { grid-area: d; }
  .trip > :nth-child(5) { grid-area: e; }
  .row { grid-template-columns: auto 1fr auto; grid-template-areas: "a b d" "c c c"; row-gap: 4px; }
  .row .dep { grid-area: a; } .row .who { grid-area: b; } .row .line { grid-area: c; color: var(--muted); font-size: 14px; } .row .st { grid-area: d; }
  .search-box { min-width: 0; flex: 1; }
}
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after { animation: none !important; transition: none !important; }
}
</style>
