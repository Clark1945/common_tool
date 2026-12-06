<script setup>
import { computed } from 'vue'

const props = defineProps({
  page: { type: Number, required: true },
  total: { type: Number, required: true }, // 總筆數
  size: { type: Number, default: 10 },
})
const emit = defineEmits(['update:page'])

const pages = computed(() => Math.max(1, Math.ceil(props.total / props.size)))
// 1 … 4 5 6 … 20：永遠顯示頭尾與目前頁前後各一頁
const items = computed(() => {
  const n = pages.value, p = props.page
  const set = new Set([1, n, p - 1, p, p + 1].filter((x) => x >= 1 && x <= n))
  const out = []
  let prev = 0
  for (const x of [...set].sort((a, b) => a - b)) {
    if (x - prev > 1) out.push('gap' + x)
    out.push(x)
    prev = x
  }
  return out
})
const from = computed(() => (props.total ? (props.page - 1) * props.size + 1 : 0))
const to = computed(() => Math.min(props.total, props.page * props.size))
const go = (n) => { if (n >= 1 && n <= pages.value && n !== props.page) emit('update:page', n) }
</script>

<template>
  <nav v-if="total > size" class="pager" aria-label="分頁">
    <span class="range">{{ from }}–{{ to }} / 共 {{ total }} 班</span>
    <div class="btns">
      <button type="button" :disabled="page <= 1" @click="go(page - 1)" aria-label="上一頁">‹</button>
      <template v-for="it in items" :key="it">
        <span v-if="typeof it === 'string'" class="gap">…</span>
        <button v-else type="button" :class="{ on: it === page }" :aria-current="it === page ? 'page' : null" @click="go(it)">{{ it }}</button>
      </template>
      <button type="button" :disabled="page >= pages" @click="go(page + 1)" aria-label="下一頁">›</button>
    </div>
  </nav>
</template>

<style>
.pager { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; padding: 12px 22px; border-top: 1px solid var(--line); }
.pager .range { color: var(--muted); font-size: 13px; }
.pager .btns { display: flex; gap: 4px; align-items: center; }
.pager button { min-width: 34px; height: 34px; padding: 0 8px; border: 1px solid transparent; border-radius: 8px; background: transparent; font: 700 14px var(--num); font-variant-numeric: tabular-nums; cursor: pointer; transition: background .12s; }
.pager button:hover:not(:disabled):not(.on) { background: #eef2fa; }
.pager button.on { background: var(--ink); color: #fff; }
.pager button:disabled { color: #b4bdcc; cursor: not-allowed; }
.pager .gap { color: var(--muted); padding: 0 4px; }
</style>
