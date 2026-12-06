<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getCollection, listCollectionPosts } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import { isVideoUrl } from '../utils/media'

const route = useRoute()
const slug = computed(() => route.params.slug)

const info = ref(null)
const posts = ref([])
const total = ref(0)
const page = ref(0)
const pageSize = 20
const hasMore = ref(true)
const loading = ref(false)
const error = ref('')
const sort = ref('newest')
const keyword = ref('') // 空 = 不限；只看某條規則命中的貼文，方便逐條檢查
const q = ref(typeof route.query.q === 'string' ? route.query.q : '') // 內文搜尋，空 = 不限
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
// 切換條件時，還在路上的舊請求回來要丟掉
let loadSeq = 0

async function loadMore() {
  if (loading.value || !hasMore.value) return
  loading.value = true
  const seq = loadSeq
  try {
    const res = await listCollectionPosts(slug.value, { page: page.value, size: pageSize, sort: sort.value, keyword: keyword.value, q: q.value })
    if (seq !== loadSeq) return
    posts.value.push(...res.content)
    total.value = res.totalElements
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
  posts.value = []
  page.value = 0
  hasMore.value = true
  await loadMore()
}

function fmtDateTime(iso) {
  return iso ? new Date(iso).toLocaleString('zh-TW') : ''
}

const sentinel = ref(null)
let observer = null

// 底部的哨兵進入視窗(提前 800px)就載入下一頁；載完若哨兵還在視窗內，要重新觀察才會再觸發
function watchSentinel() {
  if (!observer || !sentinel.value) return
  observer.unobserve(sentinel.value)
  observer.observe(sentinel.value)
}

watch([loading, () => posts.value.length], async () => {
  if (loading.value) return
  await nextTick()
  watchSentinel()
})

onMounted(async () => {
  observer = new IntersectionObserver((entries) => {
    if (entries.some((e) => e.isIntersecting)) loadMore()
  }, { rootMargin: '800px 0px' })
  if (!authState.user) return
  try {
    info.value = await getCollection(slug.value)
    await loadMore()
    await nextTick()
    watchSentinel()
  } catch (e) {
    error.value = e.message
  }
})

onBeforeUnmount(() => {
  if (observer) observer.disconnect()
  clearTimeout(qTimer)
})
</script>

<template>
  <section>
    <router-link :to="`/collections/${slug}`" class="back">← BACK TO ALBUM</router-link>

    <p v-if="authState.ready && !authState.user" class="notice">
      相簿收藏的是官方素材，只給自己看，請先 <router-link to="/login">登入</router-link>。
    </p>

    <template v-else-if="info">
      <PageTitle tag="貼文瀏覽" code="PO" :title="info.name">
        {{ total }} 則貼文 · 左邊圖片、右邊時間與內文，用來對照文字調整關鍵字
      </PageTitle>
      <p v-if="error" class="error-box">{{ error }}</p>

      <div class="toolbar">
        <label>
          RULE
          <select v-model="keyword" @change="reload">
            <option value="">全部</option>
            <option v-for="k in info.keywords" :key="k" :value="k">{{ k.split('||').join(' 或 ').split('&&').join(' 且 ') }}</option>
          </select>
        </label>
        <label>
          SORT
          <select v-model="sort" @change="reload">
            <option value="newest">新到舊</option>
            <option value="oldest">舊到新</option>
          </select>
        </label>
        <label class="search">
          SEARCH
          <input v-model="q" type="search" placeholder="搜尋貼文文字" @input="onSearchInput" @keydown.enter="reload" />
        </label>
        <button v-if="q" class="btn small" @click="clearSearch">清除搜尋</button>
      </div>

      <article v-for="p in posts" :key="p.tweetId" class="post panel">
        <div class="imgs" :class="{ multi: p.images.length > 1 }">
          <a v-for="img in p.images" :key="img.id" :href="img.url" target="_blank" rel="noopener noreferrer">
            <video v-if="isVideoUrl(img.url)" :src="img.url" controls preload="metadata" playsinline></video>
            <img v-else :src="img.url" :alt="p.text" loading="lazy" />
          </a>
        </div>
        <div class="body">
          <div class="meta">
            <span class="tag">{{ fmtDateTime(p.postedAt) }}</span>
            <span>{{ p.images.length }} PCS</span>
            <a :href="p.permalink" target="_blank" rel="noopener noreferrer">原貼文 ↗</a>
            <span class="tid">{{ p.tweetId }}</span>
          </div>
          <p class="text">{{ p.text }}</p>
        </div>
      </article>

      <p v-if="!loading && posts.length === 0" class="muted">沒有符合的貼文。</p>
      <div ref="sentinel" class="sentinel">
        <span v-if="loading">LOADING…</span>
        <span v-else-if="!hasMore && posts.length">— END —</span>
      </div>
    </template>

    <p v-else-if="error" class="error-box">{{ error }}</p>
  </section>
</template>

<style scoped>
.back { display: inline-block; margin-bottom: 14px; font: 600 11.5px/1 var(--f-mono); letter-spacing: 0.12em; text-decoration: none; }
.post { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; padding: 14px; margin: 0 0 14px; }
.imgs { display: flex; flex-direction: column; gap: 6px; }
.imgs.multi { display: grid; grid-template-columns: 1fr 1fr; align-content: start; }
.imgs img, .imgs video { display: block; width: 100%; height: auto; border: 1px solid var(--ink); background: var(--ink); }
.meta { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; font: 600 11.5px/1 var(--f-mono); color: var(--gray); margin-bottom: 10px; }
.tid { color: var(--gray-2); }
.search input { min-width: 14rem; }
.text { margin: 0; white-space: pre-wrap; word-break: break-word; line-height: 1.7; }
@media (max-width: 700px) { .post { grid-template-columns: 1fr; } }
</style>
