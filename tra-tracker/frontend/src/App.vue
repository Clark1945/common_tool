<script setup>
import { ref, onMounted, onUnmounted, watch } from 'vue'

const q = ref('')
const onlyDelayed = ref(false)
const trains = ref([])
const status = ref(null)
const error = ref('')
const open = ref(null)      // 展開中的車次
const detail = ref(null)
let timer, debounce

// 起訖站查詢
const stations = ref([])
const from = ref('')
const to = ref('')
const now = new Date()
const after = ref(String(now.getHours()).padStart(2, '0') + ':' + String(now.getMinutes()).padStart(2, '0'))
const trip = ref(null)   // null = 還沒查
const tripErr = ref('')

async function searchTrip() {
  tripErr.value = ''
  if (!from.value || !to.value) { tripErr.value = '請填起站與訖站'; return }
  try {
    const p = new URLSearchParams({ from: from.value, to: to.value, after: after.value })
    trip.value = await getJSON('/api/trip?' + p)
  } catch (e) { tripErr.value = e.message; trip.value = null }
}
function swap() { [from.value, to.value] = [to.value, from.value]; if (trip.value) searchTrip() }

async function getJSON(url) {
  const r = await fetch(url)
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || r.status)
  return r.json()
}

async function load() {
  try {
    const p = new URLSearchParams({ q: q.value.trim(), delayed: onlyDelayed.value ? '1' : '0' })
    ;[trains.value, status.value] = await Promise.all([getJSON('/api/trains?' + p), getJSON('/api/status')])
    error.value = ''
    if (trip.value) searchTrip()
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

function badge(t) {
  if (t.delayMin == null) return { text: '尚無資料', cls: 'na', tip: 'TDX 目前沒有這班車的即時資料（通常是還沒發車），不代表準點' }
  if (t.delayMin === 0) return { text: '準點', cls: 'ok' }
  return { text: `誤點 ${t.delayMin} 分`, cls: 'late' }
}
const fmt = (s) => (s ? new Date(s).toLocaleTimeString('zh-TW', { hour12: false }) : '—')

watch([q, onlyDelayed], () => { clearTimeout(debounce); debounce = setTimeout(load, 250) })
onMounted(() => { getJSON('/api/stations').then(v => stations.value = v).catch(() => {}); load(); timer = setInterval(load, 60_000) })
onUnmounted(() => { clearInterval(timer); clearTimeout(debounce) })
</script>

<template>
  <main>
    <h1>台鐵時刻與誤點</h1>

    <p class="meta" v-if="status">
      {{ status.date }}｜時刻表 {{ status.trains }} 班｜有即時資料 {{ status.withLive }} 班，誤點 {{ status.delayed }} 班｜
      最後抓取 {{ fmt(status.fetchedAt) }}
      <span v-if="status.ok === false" class="err">（失敗：{{ status.message }}）</span>
    </p>

    <section class="trip">
      <h2>起訖站查詢</h2>
      <div class="bar">
        <input v-model="from" list="stl" placeholder="起站" />
        <button type="button" @click="swap" title="對調">⇄</button>
        <input v-model="to" list="stl" placeholder="訖站" />
        <input type="time" v-model="after" title="此時間之後發車" class="time" />
        <button type="button" class="go" @click="searchTrip">查詢</button>
      </div>
      <datalist id="stl"><option v-for="s in stations" :key="s" :value="s" /></datalist>
      <p v-if="tripErr" class="err">{{ tripErr }}</p>
      <table v-if="trip && trip.length">
        <thead><tr><th>車次</th><th>車種</th><th>發車</th><th>抵達</th><th>狀態</th></tr></thead>
        <tbody>
          <tr v-for="t in trip" :key="t.trainNo" class="row-s">
            <td>{{ t.trainNo }}</td><td>{{ t.trainType }}</td><td>{{ t.dep }}</td><td>{{ t.arr }}</td>
            <td><span :class="['badge', badge(t).cls]" :title="badge(t).tip">{{ badge(t).text }}</span></td>
          </tr>
        </tbody>
      </table>
      <p v-else-if="trip" class="hint">{{ after }} 之後沒有符合的直達車次</p>
    </section>

    <h2>全部車次</h2>
    <div class="bar">
      <input v-model="q" placeholder="車次或站名，例如 123、臺北、花蓮" />
      <label><input type="checkbox" v-model="onlyDelayed" /> 只看誤點</label>
    </div>

    <p v-if="error" class="err">{{ error }}</p>
    <p v-else-if="status && !status.trains" class="hint">
      時刻表還沒有資料。確認 .env 有填 TDX 金鑰，後端啟動後會立刻抓一次。
    </p>

    <table v-if="trains.length">
      <thead><tr><th>車次</th><th>車種</th><th>起訖</th><th>發車</th><th>狀態</th></tr></thead>
      <tbody>
        <template v-for="t in trains" :key="t.trainNo">
          <tr class="row" @click="toggle(t.trainNo)">
            <td>{{ t.trainNo }}</td>
            <td>{{ t.trainType }}</td>
            <td>{{ t.startStation }} → {{ t.endStation }}</td>
            <td>{{ t.departTime }}</td>
            <td><span :class="['badge', badge(t).cls]" :title="badge(t).tip">{{ badge(t).text }}</span></td>
          </tr>
          <tr v-if="open === t.trainNo && detail" class="detail">
            <td colspan="5">
              <span v-for="s in detail.stops" :key="s.seq" class="stop">
                {{ s.station }} <small>{{ (s.dep || s.arr || '').slice(0, 5) }}</small>
              </span>
            </td>
          </tr>
        </template>
      </tbody>
    </table>
    <p v-else-if="status && status.trains" class="hint">沒有符合的車次</p>
  </main>
</template>

<style>
body { margin: 0; font-family: system-ui, "Noto Sans TC", sans-serif; background: #f6f7f9; color: #1d2330; }
main { max-width: 860px; margin: 0 auto; padding: 24px 16px 64px; }
h1 { font-size: 22px; margin: 0 0 4px; }
.meta { color: #667; font-size: 13px; margin: 0 0 16px; }
.bar { display: flex; gap: 16px; align-items: center; margin-bottom: 16px; }
.bar input[type=text], .bar > input:not([type]) { flex: 1; padding: 8px 12px; border: 1px solid #ccd; border-radius: 6px; font-size: 15px; }
table { width: 100%; border-collapse: collapse; background: #fff; border-radius: 8px; overflow: hidden; }
th, td { text-align: left; padding: 8px 12px; font-size: 14px; }
th { background: #eef0f4; font-weight: 600; }
.row { cursor: pointer; border-top: 1px solid #eef0f4; }
.row:hover { background: #f3f6fb; }
.badge { padding: 2px 8px; border-radius: 10px; font-size: 12px; white-space: nowrap; }
.ok { background: #dff5e3; color: #17692b; }
.late { background: #ffe1dc; color: #b3261e; font-weight: 600; }
.na { background: #eceef2; color: #889; }
.detail td { background: #fafbfd; line-height: 2; }
.stop { display: inline-block; margin-right: 14px; }
.stop small { color: #667; }
h2 { font-size: 16px; margin: 20px 0 8px; }
.trip { background: #fff; padding: 4px 16px 16px; border-radius: 8px; margin-bottom: 8px; }
.trip .bar { flex-wrap: wrap; gap: 8px; }
.trip .bar input { flex: 1; min-width: 90px; padding: 8px 12px; border: 1px solid #ccd; border-radius: 6px; font-size: 15px; }
.trip .bar input.time { flex: 0 0 auto; }
.trip button { padding: 8px 12px; border: 1px solid #ccd; border-radius: 6px; background: #fff; cursor: pointer; font-size: 15px; }
.trip button.go { background: #2b5fd9; color: #fff; border-color: #2b5fd9; }
.trip table { box-shadow: none; border: 1px solid #eef0f4; }
.err { color: #b3261e; }
.hint { color: #667; }
</style>
