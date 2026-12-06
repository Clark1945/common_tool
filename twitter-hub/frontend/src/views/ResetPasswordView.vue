<script setup>
import { ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { resetPassword } from '../api'

const route = useRoute()
const router = useRouter()

const token = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const error = ref('')
const loading = ref(false)
const done = ref(false)

onMounted(() => {
  token.value = route.query.token || ''
  if (!token.value) {
    error.value = '網址缺少重設憑證(token)，請重新從「忘記密碼」申請一次。'
  }
})

async function onSubmit() {
  error.value = ''
  if (newPassword.value !== confirmPassword.value) {
    error.value = '兩次輸入的密碼不一致'
    return
  }
  loading.value = true
  try {
    await resetPassword({ token: token.value, newPassword: newPassword.value })
    done.value = true
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-card">
    <div class="panel-head"><b>重設密碼</b><span>AUTH // RESET</span></div>
    <div class="panel-body">
      <div v-if="done" class="result">
        <p>密碼已經更新成功！</p>
        <button class="btn primary" @click="router.push('/login')">前往登入</button>
      </div>

      <form v-else @submit.prevent="onSubmit">
        <label class="field">
          新密碼
          <input v-model="newPassword" type="password" autocomplete="new-password" minlength="6" required :disabled="!token" />
        </label>
        <label class="field">
          確認新密碼
          <input v-model="confirmPassword" type="password" autocomplete="new-password" minlength="6" required :disabled="!token" />
        </label>
        <p v-if="error" class="error-box">{{ error }}</p>
        <button type="submit" class="btn primary" :disabled="loading || !token">{{ loading ? '處理中…' : '更新密碼' }}</button>
      </form>

      <div class="links">
        <router-link to="/login">返回登入</router-link>
      </div>
    </div>
  </div>
</template>
