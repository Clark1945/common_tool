<script setup>
import { onMounted, ref } from 'vue'
import { listFeeds } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'

const feeds = ref([])
const loading = ref(false)
const error = ref('')

onMounted(async () => {
  if (!authState.user) return
  loading.value = true
  try {
    feeds.value = await listFeeds()
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section>
    <PageTitle tag="追蹤組" code="FD" title="追蹤組">追蹤一組帳號，每天固定時間抓當天的貼文，用推特的樣子瀏覽；英文貼文可以直接查單字。</PageTitle>

    <p v-if="authState.ready && !authState.user" class="notice">請先 <router-link to="/login">登入</router-link>。</p>
    <template v-else>
      <p v-if="error" class="error-box">{{ error }}</p>
      <p v-else-if="loading" class="muted">載入中…</p>

      <h2 class="sec-h">GROUPS · {{ feeds.length }}</h2>
      <div class="list">
        <router-link v-for="(f, i) in feeds" :key="f.slug" :to="`/feeds/${f.slug}`" class="card">
          <span class="no">{{ String(i + 1).padStart(2, '0') }}</span>
          <div class="info">
            <strong>{{ f.name }}</strong>
            <span class="meta"><span class="tag">{{ f.postCount }} POSTS</span> {{ f.accounts.length }} ACCOUNTS</span>
            <span class="accounts"><span v-for="a in f.accounts" :key="a.screenName" class="acct">@{{ a.screenName }}</span></span>
          </div>
        </router-link>
      </div>
      <p v-if="!loading && !feeds.length && !error" class="muted">還沒有追蹤組。</p>
    </template>
  </section>
</template>

<style scoped>
.list { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 18px; }
.card {
  position: relative; display: grid; grid-template-columns: 56px minmax(0, 1fr); background: var(--white); border: 2px solid var(--ink);
  text-decoration: none; color: inherit; clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%); transition: transform 0.12s ease;
}
.card::after { content: ''; position: absolute; right: -1px; top: -1px; width: 23px; height: 2px; background: var(--ink); transform-origin: right top; transform: rotate(45deg) translate(1px, 0); }
.card:hover { background: var(--yellow-soft); transform: translateY(-2px); }
.no { background: var(--yellow); border-right: 2px solid var(--ink); display: grid; place-items: center; font: 800 24px/1 var(--f-latin); }
.info { display: grid; gap: 8px; padding: 12px 14px 14px; }
.info strong { font: 900 18px/1.3 var(--f-cjk); }
.meta { display: flex; align-items: center; gap: 8px; font: 600 11.5px/1 var(--f-mono); color: var(--gray); }
.accounts { display: flex; flex-wrap: wrap; gap: 4px 6px; }
.acct { font: 600 11px/1 var(--f-mono); padding: 3px 6px; background: var(--paper); border: 1px solid var(--line); }
</style>
