// 英文單字查詢小卡片的共用狀態：整個畫面只有一張卡片，滑鼠移到哪個單字就跟到哪裡。
import { reactive } from 'vue'
import { lookupWord } from './api'

export const tip = reactive({
  visible: false,
  word: '',
  rect: null, // 被指到的單字在視窗裡的位置
  loading: false,
  error: '',
  data: null,
})

// 查過的字記在記憶體裡，同一個字再指到不用再問後端
const cache = new Map()
let showTimer = null
let hideTimer = null
let seq = 0

/** 指到單字：停留 delay 毫秒才查，滑鼠快速掃過一整行不會一路查。 */
export function showTip(word, rect, delay = 200) {
  clearTimeout(hideTimer)
  clearTimeout(showTimer)
  showTimer = setTimeout(() => open(word, rect), delay)
}

async function open(word, rect) {
  const mine = ++seq
  tip.word = word
  tip.rect = rect
  tip.visible = true
  tip.error = ''
  if (cache.has(word)) {
    tip.data = cache.get(word)
    tip.loading = false
    return
  }
  tip.data = null
  tip.loading = true
  try {
    const data = await lookupWord(word)
    cache.set(word, data)
    if (mine === seq) tip.data = data
  } catch (e) {
    if (mine === seq) tip.error = e.message
  } finally {
    if (mine === seq) tip.loading = false
  }
}

/** 滑鼠離開單字：稍等一下才關，讓滑鼠有時間移進卡片(例如去按發音)。 */
export function hideTip(delay = 180) {
  clearTimeout(showTimer)
  clearTimeout(hideTimer)
  hideTimer = setTimeout(() => {
    tip.visible = false
  }, delay)
}

/** 滑鼠進到卡片上：取消關閉。 */
export function keepTip() {
  clearTimeout(hideTimer)
}

/** 用瀏覽器內建的語音朗讀(不連外部服務)；優先挑英文語音。 */
export function speak(text) {
  if (!('speechSynthesis' in window)) return
  window.speechSynthesis.cancel()
  const u = new SpeechSynthesisUtterance(text)
  u.lang = 'en-US'
  const voice = window.speechSynthesis.getVoices().find((v) => v.lang && v.lang.toLowerCase().startsWith('en-us'))
  if (voice) u.voice = voice
  u.rate = 0.9
  window.speechSynthesis.speak(u)
}
