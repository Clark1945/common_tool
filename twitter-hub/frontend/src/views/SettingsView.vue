<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { clearXCredential, getAlerts, getXCredential, sendTestAlert, setXCredential } from '../api'
import AlertBanner from '../components/AlertBanner.vue'
import { authState } from '../auth'
import PageTitle from '../components/PageTitle.vue'

const router = useRouter()

// --- X 登入憑證 ---
const cred = ref(null)
const tokenInput = ref('')
const credError = ref('')
const credSaving = ref(false)

// --- 告警 ---
const alertInfo = ref(null)
const alertMsg = ref('')
const alertBusy = ref(false)

onMounted(() => {
  if (!authState.user) {
    router.replace('/login')
    return
  }
  loadCred()
  loadAlerts()
})

async function loadAlerts() {
  try {
    alertInfo.value = await getAlerts()
  } catch (e) {
    alertMsg.value = e.message
  }
}

async function onTestAlert() {
  alertBusy.value = true
  alertMsg.value = ''
  try {
    alertInfo.value = await sendTestAlert()
    alertMsg.value = `測試信已送出到 ${alertInfo.value.recipients}，請到信箱(含垃圾信匣)確認。`
  } catch (e) {
    alertMsg.value = e.message
  } finally {
    alertBusy.value = false
  }
}

async function loadCred() {
  try {
    cred.value = await getXCredential()
  } catch (e) {
    credError.value = e.message
  }
}

async function onSaveToken() {
  credError.value = ''
  credSaving.value = true
  try {
    cred.value = await setXCredential(tokenInput.value)
    tokenInput.value = '' // 存完立刻清掉，不讓 token 留在畫面或記憶體的輸入框裡
  } catch (e) {
    credError.value = e.message
  } finally {
    credSaving.value = false
  }
}

async function onClearToken() {
  credError.value = ''
  try {
    cred.value = await clearXCredential()
  } catch (e) {
    credError.value = e.message
  }
}

const credLabel = {
  UNSET: ['未設定', ''],
  UNVERIFIED: ['已設定，等待下次同步時驗證', 'warn'],
  VALID: ['有效', 'ok'],
  INVALID: ['已失效，需要重新貼上', 'err'],
}
</script>

<template>
  <section>
    <PageTitle tag="設定" code="ST" title="設定" />

    <AlertBanner />

    <div class="panel box">
      <div class="panel-head"><b>X 登入憑證</b><span>REQUIRED</span></div>
      <div class="panel-body">
        <p class="hint">
          所有相簿都用這組憑證登入 X 來抓取，<strong>只需貼一次</strong>；失效時這裡會變紅，到時再貼一次即可。請用專用小號，不要用主帳號。
          取得方式：登入小號 → F12 → Application → Cookies → x.com → 複製 <code>auth_token</code> 的 Value，
          貼完直接關閉分頁，<strong>不要按登出</strong>（登出會讓它立刻失效）。token 加密存放，之後不會再顯示。
        </p>
        <div v-if="cred" class="cred-status">
          <span class="chip" :class="credLabel[cred.status]?.[1]">{{ credLabel[cred.status]?.[0] || cred.status }}</span>
          <span v-if="cred.lastCheckedAt" class="muted">
            最近驗證：{{ new Date(cred.lastCheckedAt).toLocaleString('zh-TW', { hour12: false }) }}
          </span>
        </div>
        <p v-if="cred?.status === 'INVALID'" class="error-box">所有相簿已暫停同步：{{ cred.lastError }}</p>
        <form class="row-form" autocomplete="off" @submit.prevent="onSaveToken">
          <input v-model="tokenInput" type="password" autocomplete="off" placeholder="貼上 auth_token 的值" />
          <button type="submit" class="btn primary" :disabled="credSaving || !tokenInput.trim()">{{ credSaving ? '儲存中...' : '儲存憑證' }}</button>
          <button v-if="cred?.configured" type="button" class="btn" @click="onClearToken">清除憑證</button>
        </form>
        <p v-if="credError" class="error">{{ credError }}</p>
      </div>
    </div>

    <div class="panel box">
      <div class="panel-head"><b>告警信</b><span>ALERT</span></div>
      <div class="panel-body">
        <p class="hint">
          憑證失效、疑似被 X 限流、連續同步失敗、或長時間沒有成功同步時，會寄信通知。
          <template v-if="alertInfo?.emailConfigured">收件人：<strong>{{ alertInfo.recipients }}</strong>。</template>
          <template v-else>
            <strong class="error">尚未啟用寄信</strong>：要設定收件人與 SMTP，請看 README「告警信」一節(設定在 <code>backend/config/application.yml</code>)。
            未設定時問題仍會顯示在本頁最上方。
          </template>
        </p>
        <div>
          <button type="button" class="btn" :disabled="alertBusy || !alertInfo?.emailConfigured" @click="onTestAlert">
            {{ alertBusy ? '寄送中...' : '寄測試信' }}
          </button>
        </div>
        <p v-if="alertMsg" class="hint">{{ alertMsg }}</p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.box { margin: 0 0 20px; }
.hint { margin: 0; color: var(--gray); font-size: 13.5px; line-height: 1.7; }
.cred-status { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.row-form { display: flex; gap: 10px; flex-wrap: wrap; }
.row-form input { flex: 1 1 16rem; }
</style>
