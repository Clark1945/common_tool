<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { login } from '../api'
import { authActions } from '../auth'

const router = useRouter()
const username = ref('')
const password = ref('')
const error = ref('')
const loading = ref(false)

async function onSubmit() {
  error.value = ''
  loading.value = true
  try {
    const res = await login({ username: username.value, password: password.value })
    authActions.afterLogin(res)
    router.push('/')
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-card">
    <div class="panel-head"><b>登入</b><span>AUTH // LOGIN</span></div>
    <div class="panel-body">
      <form @submit.prevent="onSubmit">
        <label class="field">
          使用者名稱
          <input v-model="username" type="text" autocomplete="username" required />
        </label>
        <label class="field">
          密碼
          <input v-model="password" type="password" autocomplete="current-password" required />
        </label>
        <p v-if="error" class="error-box">{{ error }}</p>
        <button type="submit" class="btn primary" :disabled="loading">{{ loading ? '登入中…' : '登入' }}</button>
      </form>
      <div class="links">
        <router-link to="/forgot-password">忘記密碼？</router-link>
        <router-link to="/register">還沒有帳號？註冊</router-link>
      </div>
    </div>
  </div>
</template>
