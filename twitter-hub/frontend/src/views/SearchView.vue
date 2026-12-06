<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { searchPosts } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import { isVideoUrl } from '../utils/media'

const route = useRoute()
const router = useRouter()

const q = ref(typeof route.query.q === 'string' ? route.query.q : '')
const sort = ref('newest')
const posts = ref([])
const total = ref(0)
const page = ref(0)
const pageSize = 20
const hasMore = ref(true)
const loading = ref(false)
const error = ref('')
const searched = ref('') // 目前結果對應的搜尋字(用來顯示「沒有結果」)
// 換搜尋字或排序時，還在路上的舊請求回來要丟掉
let loadSeq = 0
let qTimer = null

async function loadMore() {
  const term = q.value.trim()
  if (!term || loading.value || !hasMore.value) return
  loading.value = true
  const seq = loadSeq
  try {
    const res = await searchPosts(term, { page: page.value, size: pageSize, sort: sort.value })
    if (seq !== loadSeq) return
    posts.value.push(...res.content)
    total.value = res.totalElements
    hasMore.value = !res.last
    page.value++
    searched.value = term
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
  total.value = 0
  page.value = 0
  hasMore.value = true
  error.value = ''
  searched.value = ''
  // 把搜尋字放進網址，重新整理或分享連結都還在
  const term = q.value.trim()
  router.replace({ query: term ? { q: term } : {} })
  await loadMore()
}

function onInput() {
  clearTimeout(qTimer)
  qTimer = setTimeout(reload, 300)
}

function fmtDateTime(iso) {
  return iso ? new Date(iso).toLocaleString('zh-TW') : ''
}

const sentinel = ref(null)
let observer = null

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
  if (q.value.trim()) await reload()
})

onBeforeUnmount(() => {
  if (observer) observer.disconnect()
  clearTimeout(qTimer)
})
</script>

<template>
  <section>
    <PageTitle tag="搜尋" code="SR" title="搜尋貼文">用原貼文的文字，一次找遍所有相簿；英文大小寫不分。</PageTitle>

    <p v-if="authState.ready && !authState.user" class="notice">
      相簿收藏的是官方素材，只給自己看，請先 <router-link to="/login">登入</router-link>。
    </p>

    <template v-else>
      <div class="toolbar">
        <label class="search">
          SEARCH
          <input v-model="q" type="search" autofocus placeholder="輸入貼文裡的文字，例如：着せ替え" @input="onInput" @keydown.enter="reload" />
        </label>
        <label>
          SORT
          <select v-model="sort" @change="reload">
            <option value="newest">新到舊</option>
            <option value="oldest">舊到新</option>
          </select>
        </label>
      </div>

      <p v-if="error" class="error-box">{{ error }}</p>
      <p v-if="searched" class="muted count">「{{ searched }}」共 {{ total }} 則貼文</p>

      <article v-for="p in posts" :key="p.collectionSlug + p.tweetId" class="post panel">
        <div class="imgs" :class="{ multi: p.images.length > 1 }">
          <a v-for="img in p.images" :key="img.id" :href="img.url" target="_blank" rel="noopener noreferrer">
            <video v-if="isVideoUrl(img.url)" :src="img.url" controls preload="metadata" playsinline></video>
            <img v-else :src="img.url" :alt="p.text" loading="lazy" />
          </a>
        </div>
        <div class="body">
          <div class="meta">
            <router-link :to="`/collections/${p.collectionSlug}`" class="tag album">{{ p.collectionName }}</router-link>
            <span class="tag">{{ fmtDateTime(p.postedAt) }}</span>
            <span>{{ p.images.length }} PCS</span>
            <a :href="p.permalink" target="_blank" rel="noopener noreferrer">原貼文 ↗</a>
          </div>
          <p class="text">{{ p.text }}</p>
        </div>
      </article>

      <p v-if="!q.trim()" class="muted">輸入文字開始搜尋。</p>
      <p v-else-if="!loading && searched && posts.length === 0" class="muted">沒有文字含「{{ searched }}」的貼文。</p>
      <div ref="sentinel" class="sentinel">
        <span v-if="loading">LOADING…</span>
        <span v-else-if="!hasMore && posts.length">— END —</span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.search input { min-width: 18rem; }
.count { margin: 0 0 12px; font: 600 12px/1 var(--f-mono); }
.post { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; padding: 14px; margin: 0 0 14px; }
.imgs { display: flex; flex-direction: column; gap: 6px; }
.imgs.multi { display: grid; grid-template-columns: 1fr 1fr; align-content: start; }
.imgs img, .imgs video { display: block; width: 100%; height: auto; border: 1px solid var(--ink); background: var(--ink); }
.meta { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; font: 600 11.5px/1 var(--f-mono); color: var(--gray); margin-bottom: 10px; }
.album { text-decoration: none; background: var(--yellow); color: var(--ink); }
.text { margin: 0; white-space: pre-wrap; word-break: break-word; line-height: 1.7; }
@media (max-width: 700px) { .post { grid-template-columns: 1fr; } .search input { min-width: 0; width: 100%; } }
</style>
