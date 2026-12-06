<script setup>
import { computed } from 'vue'
import { keepTip, hideTip, speak, tip } from '../wordTip'

// 單字查詢小卡片(整個畫面只放一張)：音標、中文意思、詞形變化、發音。
const style = computed(() => {
  const r = tip.rect
  if (!r) return {}
  const width = 320
  const left = Math.max(8, Math.min(r.left, window.innerWidth - width - 8))
  // 下方空間不夠就放到單字上面
  if (window.innerHeight - r.bottom < 240 && r.top > 240) {
    return { left: left + 'px', bottom: window.innerHeight - r.top + 6 + 'px', width: width + 'px' }
  }
  return { left: left + 'px', top: r.bottom + 6 + 'px', width: width + 'px' }
})
</script>

<template>
  <div v-if="tip.visible" class="tip" :style="style" @mouseenter="keepTip" @mouseleave="hideTip()">
    <div class="head">
      <strong class="word">{{ tip.word }}</strong>
      <span v-if="tip.data?.phonetic" class="phonetic">/{{ tip.data.phonetic }}/</span>
      <button class="speak" title="發音" @click="speak(tip.word)">▶ SPEAK</button>
    </div>
    <div class="body">
      <p v-if="tip.loading" class="muted">QUERYING…</p>
      <p v-else-if="tip.error" class="err">{{ tip.error }}</p>
      <template v-else-if="tip.data?.found">
        <p v-if="tip.data.lemma" class="muted">是 <strong>{{ tip.data.lemma }}</strong> 的變化形</p>
        <p v-if="tip.data.glossary" class="badge">AI 術語</p>
        <ul class="tr">
          <li v-for="(line, i) in tip.data.translations" :key="i">{{ line }}</li>
        </ul>
        <p v-if="tip.data.forms.length" class="forms">
          <span v-for="f in tip.data.forms" :key="f.label + f.word">{{ f.label }} {{ f.word }}</span>
        </p>
        <p v-if="tip.data.levels.length" class="levels">
          <span v-for="l in tip.data.levels" :key="l">{{ l }}</span>
        </p>
      </template>
      <p v-else class="muted">字典裡查不到這個字(可能是專有名詞或縮寫)。</p>
    </div>
  </div>
</template>

<style scoped>
.tip { position: fixed; z-index: 60; background: var(--white); border: 2px solid var(--ink); box-shadow: 6px 6px 0 rgba(20, 20, 20, 0.85); font-size: 13.5px; line-height: 1.55; max-height: 70vh; overflow-y: auto; }
.head { display: flex; align-items: baseline; gap: 10px; padding: 8px 12px; background: var(--yellow); border-bottom: 2px solid var(--ink); }
.word { font: 800 20px/1 var(--f-latin); letter-spacing: 0.02em; }
.phonetic { font: 400 12px/1 var(--f-mono); }
.speak { margin-left: auto; border: 2px solid var(--ink); background: var(--ink); color: var(--yellow); font: 600 10.5px/1 var(--f-mono); letter-spacing: 0.1em; padding: 5px 7px; cursor: pointer; }
.speak:hover { background: #2a2a2a; }
.body { padding: 10px 12px 12px; }
.muted { color: var(--gray); margin: 0; font-size: 12.5px; }
.err { color: var(--err); margin: 0; }
.badge { display: inline-block; margin: 6px 0 0; padding: 3px 6px; background: var(--ink); color: var(--yellow); font: 600 10.5px/1 var(--f-mono); letter-spacing: 0.1em; }
.tr { margin: 8px 0 0; padding-left: 1.1rem; }
.forms { display: flex; flex-wrap: wrap; gap: 4px 12px; margin: 8px 0 0; color: var(--gray); font: 400 11.5px/1.4 var(--f-mono); }
.levels { display: flex; flex-wrap: wrap; gap: 4px; margin: 8px 0 0; }
.levels span { padding: 2px 6px; background: var(--paper); border: 1px solid var(--ink); font: 600 10.5px/1 var(--f-mono); }
</style>
