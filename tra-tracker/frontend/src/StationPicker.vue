<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'

const props = defineProps({
  groups: { type: Array, default: () => [] }, // [{county, stations:[]}]
  modelValue: { type: String, default: '' },
  label: { type: String, required: true },
  align: { type: String, default: 'left' },
})
const emit = defineEmits(['update:modelValue'])

const root = ref(null)
const trigger = ref(null)
const searchEl = ref(null)
const open = ref(false)
const active = ref('') // 左欄目前停留的縣市
const q = ref('')

const countyOf = (name) => props.groups.find((g) => g.stations.includes(name))?.county ?? ''
const current = computed(() => countyOf(props.modelValue))
const stations = computed(() => props.groups.find((g) => g.county === active.value)?.stations ?? [])
const hits = computed(() => {
  const k = q.value.trim().replace(/台/g, '臺')
  if (!k) return []
  return props.groups.flatMap((g) => g.stations.filter((s) => s.includes(k)).map((s) => ({ s, county: g.county })))
})

async function toggle() {
  open.value = !open.value
  if (open.value) {
    active.value = current.value || props.groups[0]?.county || ''
    q.value = ''
    await nextTick()
    searchEl.value?.focus()
  }
}
function pick(name) {
  emit('update:modelValue', name)
  open.value = false
  trigger.value?.focus()
}
function onDocDown(e) { if (open.value && !root.value?.contains(e.target)) open.value = false }
function onKey(e) { if (e.key === 'Escape' && open.value) { open.value = false; trigger.value?.focus() } }
onMounted(() => document.addEventListener('mousedown', onDocDown))
onBeforeUnmount(() => document.removeEventListener('mousedown', onDocDown))
watch(() => props.groups, () => { if (!active.value) active.value = props.groups[0]?.county || '' })
</script>

<template>
  <div class="sp" ref="root" @keydown="onKey">
    <button type="button" class="sp-trigger" ref="trigger" :aria-expanded="open" aria-haspopup="dialog" @click="toggle">
      <span class="sp-label">{{ label }}</span>
      <span class="sp-main">
        <span class="sp-value" :class="{ empty: !modelValue }">{{ modelValue || '選擇車站' }}</span>
        <span v-if="current" class="sp-sub">{{ current }}</span>
      </span>
      <svg class="sp-chev" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6" /></svg>
    </button>

    <div v-if="open" class="sp-panel" :class="align" role="dialog" :aria-label="label + '車站選擇'">
      <label class="sp-find">
        <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" /></svg>
        <input ref="searchEl" v-model="q" placeholder="直接輸入站名" />
      </label>

      <div v-if="q.trim()" class="sp-hits">
        <button v-for="h in hits" :key="h.s" type="button" class="sp-st" :class="{ on: h.s === modelValue }" @click="pick(h.s)">
          {{ h.s }}<small>{{ h.county }}</small>
        </button>
        <p v-if="!hits.length" class="sp-none">找不到「{{ q }}」，請確認用字（臺而非台）。</p>
      </div>

      <div v-else class="sp-cols">
        <ul class="sp-counties" role="listbox" aria-label="縣市">
          <li v-for="g in groups" :key="g.county">
            <button type="button" :class="{ on: g.county === active, has: g.county === current }"
                    @mouseenter="active = g.county" @focus="active = g.county" @click="active = g.county">
              {{ g.county }}<small>{{ g.stations.length }}</small>
            </button>
          </li>
        </ul>
        <div class="sp-stations" role="listbox" :aria-label="active + '的車站'">
          <button v-for="s in stations" :key="s" type="button" class="sp-st" :class="{ on: s === modelValue }" @click="pick(s)">{{ s }}</button>
        </div>
      </div>
    </div>
  </div>
</template>

<style>
.sp { position: relative; flex: 1; min-width: 0; }
.sp-trigger { position: relative; width: 100%; height: 68px; text-align: left; display: flex; flex-direction: column; justify-content: center; gap: 2px; padding: 8px 40px 8px 16px; border-radius: 12px; border: 1px solid rgba(255, 255, 255, .22); background: rgba(255, 255, 255, .08); color: #fff; cursor: pointer; transition: background .15s, border-color .15s; }
.sp-trigger:hover, .sp-trigger[aria-expanded="true"] { background: rgba(255, 255, 255, .15); border-color: var(--signal); }
.sp-label { font-size: 12px; color: #9fb2d6; line-height: 1.2; }
.sp-main { display: flex; align-items: baseline; gap: 8px; min-width: 0; }
.sp-value { font: 700 24px/1.15 var(--num); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.sp-value.empty { color: rgba(255, 255, 255, .45); font-weight: 500; font-size: 20px; }
.sp-sub { font-size: 12px; color: #9fb2d6; white-space: nowrap; }
.sp-chev { position: absolute; right: 14px; top: 50%; margin-top: -8px; color: #9fb2d6; transition: transform .2s; }
.sp-trigger[aria-expanded="true"] .sp-chev { transform: rotate(180deg); color: var(--signal); }

.sp-panel { position: absolute; top: calc(100% + 8px); z-index: 30; width: min(440px, calc(100vw - 40px)); background: #fff; color: var(--text); border-radius: 14px; box-shadow: 0 18px 48px -8px rgba(5, 15, 40, .55), 0 0 0 1px rgba(14, 35, 71, .08); overflow: hidden; animation: sp-in .14s ease-out; }
.sp-panel.left { left: 0; }
.sp-panel.right { right: 0; }
@keyframes sp-in { from { opacity: 0; transform: translateY(-4px); } }
.sp-find { display: flex; align-items: center; gap: 8px; padding: 0 14px; border-bottom: 1px solid var(--line); color: var(--muted); }
.sp-find input { flex: 1; border: 0; outline: 0; padding: 12px 0; background: transparent; color: var(--text); }
.sp-cols { display: grid; grid-template-columns: 150px 1fr; height: 330px; }
.sp-counties { list-style: none; margin: 0; padding: 6px; background: var(--paper); overflow-y: auto; border-right: 1px solid var(--line); }
.sp-counties button { width: 100%; display: flex; justify-content: space-between; align-items: center; border: 0; background: transparent; padding: 9px 10px; border-radius: 8px; cursor: pointer; text-align: left; }
.sp-counties button small { color: var(--muted); font-size: 12px; }
.sp-counties button:hover { background: rgba(14, 35, 71, .06); }
.sp-counties button.on { background: #fff; font-weight: 700; color: var(--ink); box-shadow: inset 3px 0 0 var(--signal), 0 1px 2px rgba(14, 35, 71, .1); }
.sp-counties button.has:not(.on)::before { content: ""; width: 6px; height: 6px; border-radius: 50%; background: var(--ink-2); margin-right: 6px; }
.sp-counties button.has:not(.on) { justify-content: flex-start; gap: 0; }
.sp-counties button.has:not(.on) small { margin-left: auto; }
.sp-stations { padding: 8px; overflow-y: auto; display: grid; grid-template-columns: 1fr 1fr; gap: 4px; align-content: start; }
.sp-hits { padding: 8px; max-height: 330px; overflow-y: auto; display: grid; grid-template-columns: 1fr 1fr; gap: 4px; align-content: start; }
.sp-st { border: 0; background: transparent; padding: 9px 12px; border-radius: 8px; text-align: left; cursor: pointer; display: flex; justify-content: space-between; align-items: baseline; gap: 6px; }
.sp-st small { color: var(--muted); font-size: 12px; }
.sp-st:hover { background: #eef2fa; }
.sp-st.on { background: var(--ink); color: #fff; font-weight: 700; }
.sp-st.on small { color: #b9c8e6; }
.sp-none { grid-column: 1 / -1; margin: 0; padding: 18px 8px; color: var(--muted); }
.sp-panel :focus-visible { outline-offset: -2px; }

@media (max-width: 720px) {
  .sp { flex: 1 1 100%; }
  .sp-panel.right { right: auto; left: 0; }
  .sp-cols { grid-template-columns: 120px 1fr; }
  .sp-stations, .sp-hits { grid-template-columns: 1fr; }
}
@media (prefers-reduced-motion: reduce) { .sp-panel { animation: none; } }
</style>
