<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getFeed, listFeedPosts, syncFeed } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import EnglishText from '../components/EnglishText.vue'
import WordTip from '../components/WordTip.vue'

const route = useRoute()
const slug = computed(() => route.params.slug)

const info = ref(null)
const posts = ref([])
const page = ref(0)
const pageSize = 20
const hasMore = ref(true)
const loading = ref(false)
const error = ref('')
const account = ref('') // 空 = 組內全部
// 切換帳號時，還在路上的舊請求回來要丟掉
let loadSeq = 0
let pollTimer = null

const STATUS_LABEL = { OK: '正常', ERROR: '失敗', RATE_LIMITED: '被限流(稍後自動繼續)' }

async function loadInfo() {
  info.value = await getFeed(slug.value)
}

async function loadMore() {
  if (loading.value || !hasMore.value) return
  loading.value = true
  const seq = loadSeq
  try {
    const res = await listFeedPosts(slug.value, { page: page.value, size: pageSize, account: account.value })
    if (seq !== loadSeq) return
    posts.value.push(...res.content)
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

async function onSync() {
  error.value = ''
  try {
    await syncFeed(slug.value)
    await loadInfo()
    startPolling()
  } catch (e) {
    error.value = e.message
  }
}

/** 同步在背景跑，每 5 秒看一次狀態，結束後重新載入貼文。 */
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

// 捲到底部附近就自動載入下一頁；載完若哨兵還在視窗內，要重新觀察才會再觸發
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

// --- 顯示用的小工具 ---
const dayFmt = new Intl.DateTimeFormat('zh-TW', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'short' })
function dayOf(iso) {
  return dayFmt.format(new Date(iso))
}
function timeOf(iso) {
  return new Date(iso).toLocaleTimeString('zh-TW', { hour: '2-digit', minute: '2-digit', hour12: false })
}
function showDay(i) {
  return i === 0 || dayOf(posts.value[i].postedAt) !== dayOf(posts.value[i - 1].postedAt)
}
function compact(n) {
  if (n == null) return ''
  if (n >= 1e6) return (n / 1e6).toFixed(1).replace(/\.0$/, '') + 'M'
  if (n >= 1e3) return (n / 1e3).toFixed(1).replace(/\.0$/, '') + 'K'
  return String(n)
}
function initial(p) {
  return (p.displayName || p.screenName).slice(0, 1).toUpperCase()
}

onMounted(async () => {
  observer = new IntersectionObserver((entries) => {
    if (entries.some((e) => e.isIntersecting)) loadMore()
  }, { rootMargin: '800px 0px' })
  if (!authState.user) return
  try {
    await loadInfo()
    await loadMore()
    await nextTick()
    watchSentinel()
    if (info.value.syncing) startPolling()
  } catch (e) {
    error.value = e.message
  }
})

onBeforeUnmount(() => {
  if (observer) observer.disconnect()
  stopPolling()
})
</script>

<template>
  <section>
    <router-link to="/feeds" class="back">← ALL GROUPS</router-link>

    <p v-if="authState.ready && !authState.user" class="notice">請先 <router-link to="/login">登入</router-link>。</p>

    <template v-else-if="info">
      <PageTitle tag="追蹤組" code="FD" :title="info.name">
        {{ info.postCount }} 則貼文 · 每天同步一次，看帳號當天說了什麼
        <template v-if="info.dailyLimit"> · 每天只留觸及最高的 {{ info.dailyLimit }} 則</template>
      </PageTitle>

      <div class="panel thin status">
        <span class="chip" :class="{ ok: info.lastSyncStatus === 'OK', warn: info.lastSyncStatus === 'RATE_LIMITED', err: info.lastSyncStatus === 'ERROR' }">
          {{ info.syncing ? 'SYNCING' : (STATUS_LABEL[info.lastSyncStatus] || '未同步') }}
        </span>
        <span v-if="info.lastSyncAt" class="status-text">
          上次同步 {{ new Date(info.lastSyncAt).toLocaleString('zh-TW') }}
          <span v-if="info.lastSyncError" class="warn">（{{ info.lastSyncError }}）</span>
        </span>
        <button class="btn small primary" :disabled="info.syncing" @click="onSync">{{ info.syncing ? '同步中…' : '立即同步' }}</button>
      </div>

      <p v-if="error" class="error-box">{{ error }}</p>

      <div class="toolbar">
        <label>
          ACCOUNT
          <select v-model="account" @change="reload">
            <option value="">全部</option>
            <option v-for="a in info.accounts" :key="a.screenName" :value="a.screenName">
              {{ a.displayName || a.screenName }} (@{{ a.screenName }}) · {{ a.postCount }}
            </option>
          </select>
        </label>
      </div>

      <template v-for="(p, i) in posts" :key="p.tweetId + p.screenName">
        <h2 v-if="showDay(i)" class="sec-h day">{{ dayOf(p.postedAt) }}</h2>
        <article class="tweet panel thin">
          <div class="avatar">
            <img v-if="p.avatarUrl" :src="p.avatarUrl" :alt="p.screenName" referrerpolicy="no-referrer" />
            <span v-else>{{ initial(p) }}</span>
          </div>
          <div class="main">
            <div class="who">
              <strong>{{ p.displayName || p.screenName }}</strong>
              <span class="handle">@{{ p.screenName }}</span>
              <a :href="p.permalink" target="_blank" rel="noopener noreferrer" class="time">{{ timeOf(p.postedAt) }}</a>
            </div>
            <EnglishText :text="p.text" :lookup="info.wordLookup" class="text" />

            <div v-if="p.images.length" class="media" :class="`n${Math.min(p.images.length, 4)}`">
              <a v-for="src in p.images" :key="src" :href="src" target="_blank" rel="noopener noreferrer">
                <img :src="src" alt="" loading="lazy" />
              </a>
            </div>
            <p v-if="p.hasVideo" class="muted">這則貼文含影片(不下載)，<a :href="p.permalink" target="_blank" rel="noopener noreferrer">到原貼文看</a></p>

            <a v-if="p.quoted" :href="p.quoted.permalink" target="_blank" rel="noopener noreferrer" class="quote">
              <template v-if="p.quoted.text">
                <div class="who">
                  <strong>{{ p.quoted.authorName || p.quoted.author }}</strong>
                  <span class="handle">@{{ p.quoted.author }}</span>
                </div>
                <EnglishText :text="p.quoted.text" :lookup="info.wordLookup" class="text" />
              </template>
              <span v-else class="muted">引用的貼文(沒有抓到內容)，點此到原貼文看</span>
            </a>

            <div class="stats">
              <span title="回覆"><i>RE</i> {{ compact(p.replyCount) || 0 }}</span>
              <span title="轉推"><i>RT</i> {{ compact(p.retweetCount) || 0 }}</span>
              <span title="引用"><i>QT</i> {{ compact(p.quoteCount) || 0 }}</span>
              <span title="按讚"><i>LK</i> {{ compact(p.likeCount) || 0 }}</span>
              <span title="觀看"><i>VW</i> {{ compact(p.viewCount) || 0 }}</span>
            </div>
          </div>
        </article>
      </template>

      <p v-if="!loading && posts.length === 0" class="muted">還沒有貼文。第一次同步後才會有；也可以按「立即同步」。</p>
      <div ref="sentinel" class="sentinel">
        <span v-if="loading">LOADING…</span>
        <span v-else-if="!hasMore && posts.length">— END —</span>
      </div>
    </template>

    <p v-else-if="error" class="error-box">{{ error }}</p>

    <!-- 滑鼠指到英文單字時顯示的查字卡片 -->
    <WordTip v-if="info?.wordLookup" />
  </section>
</template>

<style scoped>
.back { display: inline-block; margin-bottom: 14px; font: 600 11.5px/1 var(--f-mono); letter-spacing: 0.12em; text-decoration: none; }
.status { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 14px; padding: 10px 14px; margin-bottom: 16px; }
.status-text { flex: 1; min-width: 200px; font: 400 12.5px/1.5 var(--f-mono); color: var(--gray); }
.day { margin: 26px 0 10px; }
.tweet { display: flex; gap: 14px; padding: 14px 16px; margin: 0 0 10px; border-left: 5px solid var(--ink); }
.avatar { flex: 0 0 46px; width: 46px; height: 46px; border: 2px solid var(--ink); background: var(--yellow); overflow: hidden; display: flex; align-items: center; justify-content: center; font: 800 22px/1 var(--f-latin); }
.avatar img { width: 100%; height: 100%; object-fit: cover; }
.main { flex: 1; min-width: 0; }
.who { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 10px; }
.who strong { font: 900 15px/1.3 var(--f-cjk); }
.handle, .time { font: 400 12px/1 var(--f-mono); color: var(--gray); text-decoration: none; }
.time { margin-left: auto; }
.text { margin: 6px 0 4px; white-space: pre-wrap; word-break: break-word; line-height: 1.65; }
.media { display: grid; gap: 4px; margin: 10px 0; }
.media.n1 { grid-template-columns: 1fr; }
.media.n2, .media.n3, .media.n4 { grid-template-columns: 1fr 1fr; }
.media img { display: block; width: 100%; height: 100%; max-height: 28rem; object-fit: cover; background: var(--ink); border: 1px solid var(--ink); }
.media.n1 img { object-fit: contain; max-height: 32rem; }
.quote { display: block; margin: 10px 0; padding: 10px 12px; border: 2px solid var(--ink); border-left-width: 5px; background: var(--paper); text-decoration: none; color: inherit; }
.quote:hover { background: var(--yellow-soft); }
.stats { display: flex; flex-wrap: wrap; gap: 6px 16px; margin-top: 10px; font: 600 12px/1 var(--f-mono); color: var(--ink); }
.stats i { font-style: normal; font-size: 10px; letter-spacing: 0.1em; padding: 2px 4px; background: var(--ink); color: var(--yellow); margin-right: 4px; }
@media (max-width: 520px) { .tweet { padding: 12px; gap: 10px; } .avatar { flex-basis: 38px; width: 38px; height: 38px; } }
</style>
