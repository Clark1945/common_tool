<script setup>
import { onMounted, ref } from 'vue'
import { listCollections } from '../api'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'
import { isVideoUrl } from '../utils/media'

const collections = ref([])
const loading = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    collections.value = await listCollections()
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <section>
    <PageTitle tag="相簿" code="AL" title="收藏相簿">從官方帳號收集的圖片與影片，原圖保存在自己這裡，只給自己看。</PageTitle>

    <p v-if="authState.ready && !authState.user" class="notice">
      相簿收藏的是官方素材，只給自己看，請先 <router-link to="/login">登入</router-link>。
    </p>
    <template v-else>
      <p v-if="error" class="error-box">{{ error }}</p>
      <p v-else-if="loading" class="muted">載入中…</p>

      <h2 class="sec-h">ALBUMS · {{ collections.length }}</h2>
      <div class="grid">
        <router-link v-for="(c, i) in collections" :key="c.slug" :to="`/collections/${c.slug}`" class="card">
          <div class="cover">
            <video v-if="c.coverUrl && isVideoUrl(c.coverUrl)" :src="c.coverUrl + '#t=0.1'" preload="metadata" muted playsinline></video>
            <img v-else-if="c.coverUrl" :src="c.coverUrl" :alt="c.name" loading="lazy" />
            <span v-else class="empty">{{ c.syncing ? 'SYNCING…' : 'NO DATA' }}</span>
            <span class="no">{{ String(i + 1).padStart(2, '0') }}</span>
          </div>
          <div class="info">
            <strong>{{ c.name }}</strong>
            <span class="meta"><span class="tag">{{ c.imageCount }} PCS</span> @{{ c.sourceScreenName }}</span>
          </div>
        </router-link>
      </div>
    </template>
  </section>
</template>

<style scoped>
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(250px, 1fr)); gap: 18px; }
.card {
  position: relative; display: block; background: var(--white); border: 2px solid var(--ink); text-decoration: none; color: inherit;
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
  transition: transform 0.12s ease;
}
.card::after { content: ''; position: absolute; right: -1px; top: -1px; width: 23px; height: 2px; background: var(--ink); transform-origin: right top; transform: rotate(45deg) translate(1px, 0); }
.card:hover { background: var(--yellow-soft); transform: translateY(-2px); }
.cover { position: relative; aspect-ratio: 16 / 9; background: var(--ink); display: flex; align-items: center; justify-content: center; border-bottom: 2px solid var(--ink); }
.cover img, .cover video { width: 100%; height: 100%; object-fit: cover; }
.cover .empty { font: 600 11px/1 var(--f-mono); letter-spacing: 0.2em; color: var(--yellow); }
.cover .no { position: absolute; left: 0; top: 0; background: var(--yellow); color: var(--ink); font: 800 16px/1 var(--f-latin); padding: 5px 9px; }
.info { display: grid; gap: 8px; padding: 12px 14px 14px; }
.info strong { font: 900 17px/1.3 var(--f-cjk); }
.meta { display: flex; align-items: center; gap: 8px; font: 600 11.5px/1 var(--f-mono); color: var(--gray); }
</style>
