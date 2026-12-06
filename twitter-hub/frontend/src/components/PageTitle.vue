<script setup>
// 頁面標題區(黃色標籤 + 方括號白框 + 三色條 + 斜線網紋)；各頁面用它取代各自的 h2。
defineProps({
  tag: { type: String, default: '' }, // 黃色小標籤，例如「相簿」
  title: { type: String, required: true },
  code: { type: String, default: '' }, // 小標籤右側的灰色方塊，放簡短代號，例如 AL
})
</script>

<template>
  <header class="title">
    <div v-if="tag" class="title-tag">
      <span>{{ tag }}</span>
      <i v-if="code">{{ code }}</i>
    </div>
    <div class="title-main"><h1>{{ title }}</h1></div>
    <div class="tri"><span></span><span></span><span></span></div>
    <div class="hatch"></div>
    <p v-if="$slots.default" class="lede"><slot /></p>
  </header>
</template>
