<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { getAlerts } from '../api'

// 管理頁最上方的警示列。URGENT(紅色)是會寄信的告警；WARNING(琥珀色)是不緊急、只顯示在這裡的提醒
// (例如 AniList / Annict / 追蹤數查詢失敗)。每分鐘自動更新一次。
const info = ref(null)
let timer = null

const urgent = computed(() => (info.value?.alerts || []).filter((a) => a.level === 'URGENT'))
const warnings = computed(() => (info.value?.alerts || []).filter((a) => a.level === 'WARNING'))

async function load() {
  try {
    info.value = await getAlerts()
  } catch {
    // 沒登入或暫時連不上：不顯示警示列，也不打斷頁面
  }
}

onMounted(() => {
  load()
  timer = setInterval(load, 60000)
})
onBeforeUnmount(() => clearInterval(timer))

function when(iso) {
  return new Date(iso).toLocaleString('zh-TW', { hour12: false })
}

defineExpose({ reload: load })
</script>

<template>
  <div>
    <section v-if="urgent.length" class="banner urgent">
      <strong>目前有 {{ urgent.length }} 個未解決的告警(已寄信通知)</strong>
      <ul>
        <li v-for="a in urgent" :key="a.key">
          <b>{{ a.subject }}</b>（{{ when(a.since) }} 起）<br />
          <span class="detail">{{ a.detail }}</span>
        </li>
      </ul>
    </section>

    <section v-if="warnings.length" class="banner warning">
      <strong>有 {{ warnings.length }} 個需要處理的提醒（不緊急，不會寄信）</strong>
      <ul>
        <li v-for="a in warnings" :key="a.key">
          <b>{{ a.subject }}</b>（{{ when(a.since) }} 起）<br />
          <span class="detail">{{ a.detail }}</span>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.banner { position: relative; margin: 0 0 16px; padding: 12px 14px 12px 40px; font-size: 13.5px; border: 2px solid var(--ink); }
.banner::before { content: '!'; position: absolute; left: 11px; top: 13px; width: 17px; height: 17px; background: var(--ink); color: var(--yellow); font: 700 12px/17px var(--f-mono); text-align: center; }
.banner ul { margin: 6px 0 0; padding-left: 1.1rem; }
.detail { font: 400 12px/1.6 var(--f-mono); white-space: pre-wrap; }
.urgent { border-color: var(--err); background: var(--white); color: var(--err); }
.urgent::before { background: var(--err); color: var(--white); }
.warning { background: repeating-linear-gradient(-45deg, rgba(255, 230, 0, 0.35) 0 6px, rgba(255, 230, 0, 0.12) 6px 12px); color: var(--warn); }
</style>
