<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { register } from '../api'
import { authActions } from '../auth'

const router = useRouter()
const email = ref('')
const username = ref('')
const age = ref('')
const password = ref('')
const error = ref('')
const loading = ref(false)

async function onSubmit() {
  error.value = ''
  loading.value = true
  try {
    const res = await register({
      email: email.value,
      username: username.value,
      age: Number(age.value),
      password: password.value,
    })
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
    <div class="panel-head"><b>註冊</b><span>AUTH // REGISTER</span></div>
    <div class="panel-body">
      <form @submit.prevent="onSubmit">
        <label class="field">
          Email
          <input v-model="email" type="email" autocomplete="email" required />
        </label>
        <label class="field">
          使用者名稱
          <input v-model="username" type="text" autocomplete="username" minlength="3" maxlength="50" required />
        </label>
        <label class="field">
          年齡
          <input v-model="age" type="number" min="1" max="150" required />
        </label>
        <label class="field">
          密碼
          <input v-model="password" type="password" autocomplete="new-password" minlength="6" required />
        </label>
        <p v-if="error" class="error-box">{{ error }}</p>
        <button type="submit" class="btn primary" :disabled="loading">{{ loading ? '註冊中…' : '註冊' }}</button>
      </form>
      <div class="links">
        <router-link to="/login">已經有帳號？登入</router-link>
      </div>
    </div>
  </div>
</template>
