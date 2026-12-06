<script setup>
import { computed, ref } from 'vue'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import { compressImage, filesFromDrop, formatBytes, isSupported, outputName } from '../utils/imageCompress'
import { createZip } from '../utils/zip'

// 圖片壓縮：全部在瀏覽器本機處理，檔案不會上傳到任何地方。
const items = ref([])
const quality = ref(80) // JPG 品質 40~95
const maxEdge = ref(0) // 最長邊上限，0 = 不縮小
const jpgMode = ref('jpeg') // jpeg = 重新壓縮(有損)；jxl = 無損轉 JXL(後端)
const pngMode = ref('png') // png = 保持 PNG；jpeg = 轉成 JPG；webp = 無損 WebP(後端)
const running = ref(false)
const dragging = ref(false)
const skipped = ref(0)
const notice = ref('')
let nextId = 1

const opts = () => ({ quality: quality.value / 100, maxEdge: Number(maxEdge.value), jpgMode: jpgMode.value, pngMode: pngMode.value })
const needsServer = computed(() => jpgMode.value === 'jxl' || pngMode.value === 'webp')

function addFiles(list) {
  let skip = 0
  for (const { file, path } of list) {
    if (!isSupported(file)) {
      skip++
      continue
    }
    items.value.push({
      id: nextId++, path, file, origSize: file.size,
      status: 'waiting', // waiting | working | done | kept | error
      newSize: 0, blob: null, outPath: path, error: '',
    })
  }
  skipped.value = skip
}

function onPick(e, folder) {
  const files = [...e.target.files].map((file) => ({
    file,
    path: folder && file.webkitRelativePath ? file.webkitRelativePath : file.name,
  }))
  addFiles(files)
  e.target.value = '' // 讓同一批檔案可以再選一次
}

async function onDrop(e) {
  dragging.value = false
  addFiles(await filesFromDrop(e.dataTransfer))
}

async function run() {
  if (running.value) return
  running.value = true
  notice.value = ''
  const o = opts()
  // 一張一張處理：大圖同時解碼很吃記憶體
  for (const it of items.value) {
    if (it.status === 'working') continue
    it.status = 'working'
    it.error = ''
    try {
      const r = await compressImage(it.file, o)
      it.blob = r.blob
      it.newSize = r.blob.size
      it.outPath = outputName(it.path, r.ext)
      it.status = r.kept ? 'kept' : 'done'
    } catch (e) {
      it.status = 'error'
      it.error = e.message || '無法處理這個檔案'
    }
  }
  running.value = false
}

function clearAll() {
  items.value = []
  skipped.value = 0
  notice.value = ''
}

function remove(id) {
  items.value = items.value.filter((i) => i.id !== id)
}

function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10000)
}

function downloadOne(it) {
  saveBlob(it.blob, it.outPath.split('/').pop())
}

const finished = computed(() => items.value.filter((i) => i.blob))
const totalOrig = computed(() => finished.value.reduce((n, i) => n + i.origSize, 0))
const totalNew = computed(() => finished.value.reduce((n, i) => n + i.newSize, 0))
const saved = computed(() => (totalOrig.value ? Math.round((1 - totalNew.value / totalOrig.value) * 100) : 0))

async function downloadAll() {
  notice.value = '打包中…'
  try {
    const files = []
    const used = new Set()
    for (const it of finished.value) {
      let name = it.outPath
      // 同名(例如 a.png 和 a.jpg 都變成 a.jpg)會互相覆蓋，加上序號
      while (used.has(name)) name = name.replace(/(\.[^./]+)?$/, (m) => `_${it.id}${m}`)
      used.add(name)
      files.push({ name, data: new Uint8Array(await it.blob.arrayBuffer()) })
    }
    saveBlob(createZip(files), `compressed_${new Date().toISOString().slice(0, 10)}.zip`)
    notice.value = `已下載 ${files.length} 個檔案`
  } catch (e) {
    notice.value = '打包失敗：' + e.message
  }
}

function pct(it) {
  return it.origSize ? Math.round((1 - it.newSize / it.origSize) * 100) : 0
}
const STATUS = { waiting: '等待中', working: '處理中…', done: '完成', kept: '已經夠小，沿用原檔', error: '失敗' }
</script>

<template>
  <section>
    <PageTitle tag="工具" code="IM" title="圖片壓縮">
      支援 JPG、PNG，可以選檔案、選整個資料夾，或直接把檔案/資料夾拖進來。<strong>全部在你的瀏覽器裡處理，不會上傳到任何地方。</strong>
      重新壓縮會去掉照片裡的拍攝位置等中繼資料。
    </PageTitle>

    <div
      class="drop"
      :class="{ on: dragging }"
      @dragover.prevent="dragging = true"
      @dragleave.prevent="dragging = false"
      @drop.prevent="onDrop"
    >
      <p class="drop-t">DROP FILES / FOLDERS HERE</p>
      <p class="muted">把圖片或資料夾拖到這裡</p>
      <div class="pick">
        <label class="btn yellow">
          選擇圖片
          <input type="file" accept="image/jpeg,image/png" multiple hidden @change="onPick($event, false)" />
        </label>
        <label class="btn yellow">
          選擇資料夾
          <input type="file" webkitdirectory multiple hidden @change="onPick($event, true)" />
        </label>
      </div>
    </div>
    <p v-if="skipped" class="muted warn">有 {{ skipped }} 個檔案不是 JPG / PNG，已略過。</p>

    <h2 class="sec-h">OPTIONS</h2>
    <div class="panel opts">
      <label>
        <span class="lb">JPG 品質 <b>{{ quality }}</b></span>
        <span class="ctl"><input v-model.number="quality" type="range" min="40" max="95" step="1" /> <span class="muted">越低越小，80 通常看不出差別</span></span>
      </label>
      <label>
        <span class="lb">縮小尺寸(最長邊)</span>
        <select v-model.number="maxEdge">
          <option :value="0">不縮小</option>
          <option :value="3840">3840 px</option>
          <option :value="2560">2560 px</option>
          <option :value="1920">1920 px</option>
          <option :value="1280">1280 px</option>
        </select>
      </label>
      <label>
        <span class="lb">JPG 處理</span>
        <select v-model="jpgMode">
          <option value="jpeg">重新壓縮(有損，依上面的品質)</option>
          <option value="jxl">轉成 JXL(無損，可還原成原本的 JPG)</option>
        </select>
      </label>
      <label>
        <span class="lb">PNG 處理</span>
        <select v-model="pngMode">
          <option value="png">保持 PNG(不失真)</option>
          <option value="jpeg">轉成 JPG(省最多，透明的地方會變白色)</option>
          <option value="webp">轉成無損 WebP(像素完全相同)</option>
        </select>
      </label>
      <p class="muted">重新編碼後如果沒有比較小，就沿用原檔。</p>
      <p v-if="needsServer" class="muted warn">
        JXL、無損 WebP 由後端轉換，<strong>檔案會傳到後端</strong>(你自己的伺服器)，需要<template v-if="authState.user">登入(已登入)</template><template v-else><router-link to="/login">先登入</router-link></template>；
        轉完會驗證確實無損，不能保證無損的那張會被略過。無損轉換不會縮小尺寸。
        JXL 檔案目前多數看圖軟體與瀏覽器還打不開。
      </p>
    </div>

    <div class="actions">
      <button class="btn primary" :disabled="running || !items.length" @click="run">
        {{ running ? '壓縮中…' : '開始壓縮' }}
      </button>
      <button class="btn" :disabled="!finished.length" @click="downloadAll">下載全部(ZIP)</button>
      <button class="btn" :disabled="running || !items.length" @click="clearAll">清空</button>
      <span v-if="notice" class="muted">{{ notice }}</span>
    </div>

    <p v-if="finished.length" class="summary">
      已處理 {{ finished.length }} / {{ items.length }} 個：{{ formatBytes(totalOrig) }} → <strong>{{ formatBytes(totalNew) }}</strong>
      (省 {{ saved }}%)
    </p>

    <div v-if="items.length" class="tbl-wrap">
      <table class="list">
        <thead>
          <tr><th>檔案</th><th>原大小</th><th>壓縮後</th><th>節省</th><th>狀態</th><th></th></tr>
        </thead>
        <tbody>
          <tr v-for="it in items" :key="it.id" :class="it.status">
            <td class="path" :title="it.path">{{ it.path }}</td>
            <td>{{ formatBytes(it.origSize) }}</td>
            <td>{{ it.blob ? formatBytes(it.newSize) : '' }}</td>
            <td>{{ it.blob ? pct(it) + '%' : '' }}</td>
            <td :title="it.error">{{ STATUS[it.status] }}<span v-if="it.error">：{{ it.error }}</span></td>
            <td class="ops">
              <button v-if="it.blob" class="btn small" @click="downloadOne(it)">下載</button>
              <button class="btn small" :disabled="running" @click="remove(it.id)">移除</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.drop {
  margin: 0 0 20px; padding: 28px 16px; text-align: center; border: 2px dashed var(--ink);
  background: repeating-linear-gradient(-45deg, rgba(0, 0, 0, 0.035) 0 1.5px, transparent 1.5px 8px), var(--white);
  transition: background-color 0.15s ease;
}
.drop.on { background: var(--yellow-soft); border-style: solid; }
.drop-t { margin: 0 0 4px; font: 800 22px/1.2 var(--f-latin); letter-spacing: 0.1em; }
.pick { display: flex; flex-wrap: wrap; justify-content: center; gap: 12px; margin-top: 14px; }
.opts { display: grid; gap: 14px; padding: 16px; margin-bottom: 20px; }
.opts label { display: grid; grid-template-columns: 180px minmax(0, 1fr); align-items: center; gap: 8px 14px; font-size: 14px; }
.lb { font: 600 12px/1.3 var(--f-mono); letter-spacing: 0.06em; color: var(--gray); }
.lb b { color: var(--ink); font-size: 15px; margin-left: 6px; }
.ctl { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
.opts input[type='range'] { width: 12rem; }
.opts select { max-width: 100%; justify-self: start; }
@media (max-width: 560px) { .opts label { grid-template-columns: 1fr; } }
.actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin: 0 0 16px; }
.summary { margin: 0 0 16px; padding: 10px 14px; background: var(--yellow); border: 2px solid var(--ink); font: 600 13px/1.5 var(--f-mono); }
.tbl-wrap { overflow-x: auto; border: 2px solid var(--ink); background: var(--white); }
.list { width: 100%; border-collapse: collapse; font-size: 13.5px; }
.list th, .list td { padding: 8px 12px; text-align: left; border-bottom: 1px solid var(--line); }
.list th { background: var(--yellow); border-bottom: 2px solid var(--ink); font: 600 11.5px/1 var(--f-mono); letter-spacing: 0.1em; white-space: nowrap; }
.list td:nth-child(2), .list td:nth-child(3), .list td:nth-child(4) { font-family: var(--f-mono); white-space: nowrap; }
.path { max-width: 22rem; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ops { white-space: nowrap; }
.ops .btn { margin-left: 6px; }
tr.error td { color: var(--err); }
tr.kept td { color: var(--gray); }
tr.working td { background: var(--yellow-soft); }
</style>
