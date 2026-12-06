<script setup>
import { computed } from 'vue'
import { hideTip, showTip } from '../wordTip'

// 英文內文：每個單字都能用滑鼠指到查中文與發音；中文或日文內文原樣顯示，不處理。
const props = defineProps({
  text: { type: String, default: '' },
  // false = 這個追蹤組沒開英文查字，原樣顯示
  lookup: { type: Boolean, default: true },
})

const CJK = /[぀-ヿ㐀-鿿]/g
const LATIN_WORD = /[A-Za-z][A-Za-z'’-]*/g
// 網址、@帳號、#標籤不是單字，原樣放過
const TOKEN = /(https?:\/\/\S+|[@#][A-Za-z0-9_]+)|([A-Za-z][A-Za-z'’-]*)/g

// 以英文為主才處理：至少 3 個英文單字，而且中日文字元很少
const isEnglish = computed(() => {
  if (!props.lookup) return false
  const t = props.text || ''
  const words = (t.match(LATIN_WORD) || []).length
  const cjk = (t.match(CJK) || []).length
  return words >= 3 && cjk * 4 < words
})

const tokens = computed(() => {
  const t = props.text || ''
  if (!isEnglish.value) return [{ text: t, word: false }]
  const out = []
  let last = 0
  for (const m of t.matchAll(TOKEN)) {
    if (m.index > last) out.push({ text: t.slice(last, m.index), word: false })
    out.push({ text: m[0], word: !!m[2] })
    last = m.index + m[0].length
  }
  if (last < t.length) out.push({ text: t.slice(last), word: false })
  return out
})

function wordOf(e) {
  const el = e.target
  return el && el.dataset ? el.dataset.w : null
}
function onOver(e) {
  const w = wordOf(e)
  if (w) showTip(w, e.target.getBoundingClientRect())
}
function onOut(e) {
  if (wordOf(e)) hideTip()
}
// 手機沒有滑鼠：點一下單字立刻顯示
function onClick(e) {
  const w = wordOf(e)
  if (w) showTip(w, e.target.getBoundingClientRect(), 0)
}
</script>

<template>
  <p class="en-text" @mouseover="onOver" @mouseout="onOut" @click="onClick">
    <template v-for="(t, i) in tokens" :key="i"><span v-if="t.word" class="w" :data-w="t.text">{{ t.text }}</span><template v-else>{{ t.text }}</template></template>
  </p>
</template>

<style scoped>
.w { cursor: help; border-radius: 3px; }
.w:hover { background: var(--yellow); }
</style>
