<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { getCollection, listCollectionImages, syncCollection } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import { isVideoUrl } from '../utils/media'

const route = useRoute()
const slug = computed(() => route.params.slug)

const info = ref(null)
const images = ref([])
const page = ref(0)
const pageSize = 40
const hasMore = ref(true)
const loading = ref(false)
const error = ref('')
const viewing = ref(-1) // 燈箱目前看的圖片索引，-1 = 關閉
let pollTimer = null

// 排序：newest = 發文時間新到舊(預設)、oldest = 舊到新；記住上次的選擇(讀寫失敗就用預設，不影響使用)
const SORT_KEY = 'twitterhub_collection_sort'
function readSort() {
  try {
    return localStorage.getItem(SORT_KEY) === 'oldest' ? 'oldest' : 'newest'
  } catch {
    return 'newest'
  }
}
const sort = ref(readSort())
// 內文搜尋：輸入後停 300ms 才送出，避免每打一個字就查一次
const q = ref(typeof route.query.q === 'string' ? route.query.q : '')
let qTimer = null
function onSearchInput() {
  clearTimeout(qTimer)
  qTimer = setTimeout(reload, 300)
}
function clearSearch() {
  q.value = ''
  clearTimeout(qTimer)
  reload()
}
// 每次重新載入就加 1：切換排序時，還在路上的舊請求回來要丟掉，不然舊排序的圖會混進新列表
let loadSeq = 0

const STATUS_CHIP = { OK: 'ok', RATE_LIMITED: 'warn', ERROR: 'err' }
const STATUS_LABEL = { OK: '正常', ERROR: '失敗', RATE_LIMITED: '被限流(稍後自動繼續)' }

const current = computed(() => (viewing.value >= 0 ? images.value[viewing.value] : null))

async function loadInfo() {
  info.value = await getCollection(slug.value)
}

async function loadMore() {
  if (loading.value || !hasMore.value) return
  loading.value = true
  const seq = loadSeq
  try {
    const res = await listCollectionImages(slug.value, { page: page.value, size: pageSize, sort: sort.value, q: q.value })
    if (seq !== loadSeq) return // 排序已經換了，這份是舊排序的結果
    images.value.push(...res.content)
    hasMore.value = !res.last
    page.value++
  } catch (e) {
    if (seq === loadSeq) error.value = e.message
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function reload() {
  loadSeq++
  loading.value = false
  images.value = []
  page.value = 0
  hasMore.value = true
  viewing.value = -1
  await loadMore()
}

function onSortChange() {
  try {
    localStorage.setItem(SORT_KEY, sort.value)
  } catch {
    // 存不了就算了，只是下次不會記住
  }
  reload()
}

async function onSync(full = false) {
  error.value = ''
  try {
    await syncCollection(slug.value, full)
    await loadInfo()
    startPolling()
  } catch (e) {
    error.value = e.message
  }
}

/** 同步在背景跑(第一次回補要幾分鐘)，每 5 秒看一次狀態，結束後重新載入圖片。 */
function startPolling() {
  stopPolling()
  pollTimer = setInterval(async () => {
    try {
      await loadInfo()
      if (!info.value.syncing) {
        stopPolling()
        await reload()
      }
    } catch {
      stopPolling()
    }
  }, 5000)
}

function stopPolling() {
  if (pollTimer) clearInterval(pollTimer)
  pollTimer = null
}

function open(i) { viewing.value = i }
function close() { viewing.value = -1 }
function step(d) {
  const n = viewing.value + d
  if (n >= 0 && n < images.value.length) viewing.value = n
}
function onKey(e) {
  if (viewing.value < 0) return
  if (e.key === 'Escape') close()
  else if (e.key === 'ArrowLeft') step(-1)
  else if (e.key === 'ArrowRight') step(1)
}

function fmtDate(iso) {
  return iso ? new Date(iso).toLocaleDateString('zh-TW') : ''
}

onMounted(async () => {
  window.addEventListener('keydown', onKey)
  if (!authState.user) return
  try {
    await loadInfo()
    await loadMore()
    if (info.value.syncing) startPolling()
  } catch (e) {
    error.value = e.message
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  stopPolling()
  clearTimeout(qTimer)
})
</script>

<template>
  <section>
    <router-link to="/collections" class="back">← ALL ALBUMS</router-link>

    <p v-if="authState.ready && !authState.user" class="notice">
      相簿收藏的是官方素材，只給自己看，請先 <router-link to="/login">登入</router-link>。
    </p>

    <template v-else-if="info">
      <PageTitle tag="相簿" code="AL" :title="info.name">
        {{ info.imageCount }} 件 · 來源 @{{ info.sourceScreenName }}<br />
        規則：{{ info.keywords.map((k) => k.split('||').join(' 或 ').split('&&').join(' 且 ')).join('、') }}
      </PageTitle>

      <div class="panel thin status">
        <span class="chip" :class="STATUS_CHIP[info.lastSyncStatus]">{{ info.syncing ? 'SYNCING' : (STATUS_LABEL[info.lastSyncStatus] || '未同步') }}</span>
        <span class="status-text" v-if="info.lastSyncAt">
          上次同步 {{ new Date(info.lastSyncAt).toLocaleString('zh-TW') }}
          <span v-if="info.lastSyncError" class="warn">（{{ info.lastSyncError }}）</span>
        </span>
        <span class="status-actions">
          <button class="btn small primary" :disabled="info.syncing" @click="onSync(false)">{{ info.syncing ? '同步中…' : '立即同步' }}</button>
          <button class="link-btn" :disabled="info.syncing" title="重掃整個回溯期，補上可能漏掉的(已存的不會重複)" @click="onSync(true)">完整重新回補</button>
        </span>
      </div>

      <p v-if="info.syncing && !info.backfillDone" class="notice">
        第一次同步正在回補歷史貼文，需要一段時間；完成後內容會自動出現在下面。
      </p>
      <p v-if="error" class="error-box">{{ error }}</p>

      <div class="toolbar">
        <label>
          SORT
          <select v-model="sort" @change="onSortChange">
            <option value="newest">發文時間：新到舊</option>
            <option value="oldest">發文時間：舊到新</option>
          </select>
        </label>
        <label class="search">
          SEARCH
          <input v-model="q" type="search" placeholder="搜尋貼文文字" @input="onSearchInput" @keydown.enter="reload" />
        </label>
        <button v-if="q" class="btn small" @click="clearSearch">清除搜尋</button>
        <router-link :to="{ path: `/collections/${slug}/posts`, query: q.trim() ? { q: q.trim() } : {} }" class="btn small yellow">貼文瀏覽 →</router-link>
      </div>

      <div class="wall">
        <button v-for="(img, i) in images" :key="img.id" class="thumb" @click="open(i)">
          <!-- 影片相簿：縮圖用影片本身的第一格(只載入中繼資料，不會一次下載全部影片)，點開才播放 -->
          <video v-if="isVideoUrl(img.url)" :src="img.url + '#t=0.1'" preload="metadata" muted playsinline></video>
          <img v-else :src="img.url" :alt="img.text" loading="lazy" />
          <span v-if="isVideoUrl(img.url)" class="play-badge">▶</span>
          <span class="date-badge">{{ fmtDate(img.postedAt) }}</span>
        </button>
      </div>

      <p v-if="!loading && images.length === 0 && q.trim()" class="muted">沒有文字含「{{ q.trim() }}」的內容。</p>
      <p v-else-if="!loading && images.length === 0 && !info.syncing" class="muted">還沒有內容。按「立即同步」開始收集。</p>
      <button v-if="hasMore && images.length" class="btn more" :disabled="loading" @click="loadMore">
        {{ loading ? '載入中…' : '載入更多' }}
      </button>
    </template>

    <p v-else-if="error" class="error-box">{{ error }}</p>

    <!-- 燈箱 -->
    <div v-if="current" class="lightbox" @click.self="close">
      <button class="nav prev" :disabled="viewing === 0" @click="step(-1)">‹</button>
      <figure>
        <video v-if="isVideoUrl(current.url)" :key="current.id" :src="current.url" controls autoplay playsinline></video>
        <img v-else :src="current.url" :alt="current.text" />
        <figcaption>
          <span>{{ fmtDate(current.postedAt) }}</span>
          <span v-if="current.width">{{ current.width }}×{{ current.height }}</span>
          <a :href="current.permalink" target="_blank" rel="noopener noreferrer">原貼文</a>
          <a :href="current.url" download>{{ isVideoUrl(current.url) ? '下載影片' : '下載原圖' }}</a>
        </figcaption>
      </figure>
      <button class="nav next" :disabled="viewing === images.length - 1" @click="step(1)">›</button>
      <button class="close" @click="close">✕</button>
    </div>
  </section>
</template>

<style scoped>
.back { display: inline-block; margin-bottom: 14px; font: 600 11.5px/1 var(--f-mono); letter-spacing: 0.12em; text-decoration: none; }
.status { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 14px; padding: 10px 14px; margin-bottom: 16px; }
.status-text { flex: 1; min-width: 200px; font: 400 12.5px/1.5 var(--f-mono); color: var(--gray); }
.status-actions { display: flex; align-items: center; gap: 14px; margin-left: auto; }
.wall { columns: 3 220px; column-gap: 10px; }
.thumb {
  position: relative; display: block; width: 100%; margin: 0 0 10px; padding: 0; background: var(--ink);
  border: 2px solid var(--ink); cursor: zoom-in; break-inside: avoid;
}
.thumb:hover { border-color: var(--yellow); outline: 2px solid var(--ink); outline-offset: -2px; }
.thumb img, .thumb video { display: block; width: 100%; height: auto; }
.date-badge { position: absolute; left: 0; bottom: 0; padding: 4px 7px; background: var(--ink); color: var(--yellow); font: 600 10.5px/1 var(--f-mono); letter-spacing: 0.06em; pointer-events: none; }
.play-badge { position: absolute; right: 0; top: 0; padding: 5px 9px; background: var(--yellow); color: var(--ink); font-size: 0.8rem; line-height: 1; pointer-events: none; }
.search input { min-width: 14rem; }
.more { display: flex; margin: 22px auto 0; }
.lightbox { position: fixed; inset: 0; z-index: 50; background: rgba(10, 10, 10, 0.93); display: flex; align-items: center; justify-content: center; }
.lightbox figure { margin: 0; max-width: 92vw; max-height: 92vh; display: flex; flex-direction: column; align-items: center; gap: 0.6rem; }
.lightbox img, .lightbox video { max-width: 92vw; max-height: 82vh; object-fit: contain; border: 2px solid var(--yellow); background: #000; }
.lightbox figcaption { color: #ddd; font: 600 12px/1 var(--f-mono); letter-spacing: 0.06em; display: flex; flex-wrap: wrap; gap: 1.2rem; }
.lightbox figcaption a { color: var(--yellow); }
.lightbox figcaption a:hover { background: none; text-decoration: underline; }
.nav, .close { position: absolute; background: var(--yellow); color: var(--ink); border: 2px solid var(--ink); cursor: pointer; font-weight: 900; }
.nav { top: 50%; transform: translateY(-50%); width: 3rem; height: 3.4rem; font-size: 2rem; line-height: 1; }
.nav:disabled { opacity: 0.25; cursor: default; }
.prev { left: 1rem; }
.next { right: 1rem; }
.close { top: 1rem; right: 1rem; width: 2.6rem; height: 2.6rem; font-size: 1.1rem; }
</style>
