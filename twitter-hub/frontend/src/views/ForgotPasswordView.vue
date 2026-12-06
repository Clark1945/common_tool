<script setup>
import { ref } from 'vue'
import { forgotPassword } from '../api'

const email = ref('')
const error = ref('')
const loading = ref(false)
const result = ref(null) // { message, devResetUrl }

async function onSubmit() {
  error.value = ''
  result.value = null
  loading.value = true
  try {
    result.value = await forgotPassword({ email: email.value })
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-card">
    <div class="panel-head"><b>忘記密碼</b><span>AUTH // RECOVER</span></div>
    <div class="panel-body">
      <p class="hint">輸入註冊時使用的 email，系統會產生一組重設密碼連結。</p>

      <form v-if="!result" @submit.prevent="onSubmit">
        <label class="field">
          Email
          <input v-model="email" type="email" autocomplete="email" required />
        </label>
        <p v-if="error" class="error-box">{{ error }}</p>
        <button type="submit" class="btn primary" :disabled="loading">{{ loading ? '處理中…' : '取得重設連結' }}</button>
      </form>

      <div v-else class="result">
        <p>{{ result.message }}</p>
        <p v-if="result.devResetUrl">
          <router-link :to="result.devResetUrl.replace(/^https?:\/\/[^/]+/, '')">點此前往重設密碼 →</router-link>
        </p>
        <p class="hint">(開發模式：目前沒有接寄信服務，重設連結直接顯示在這裡；正式使用時應改寄到信箱。)</p>
      </div>

      <div class="links">
        <router-link to="/login">返回登入</router-link>
      </div>
    </div>
  </div>
</template>
