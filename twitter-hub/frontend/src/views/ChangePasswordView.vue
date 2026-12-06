<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { changePassword } from '../api'
import { authState } from '../auth'

const router = useRouter()
const currentPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const error = ref('')
const loading = ref(false)
const done = ref(false)

onMounted(() => {
  // 這個頁面要登入才能用，沒登入就導回登入頁
  if (!authState.user) {
    router.replace('/login')
  }
})

async function onSubmit() {
  error.value = ''
  if (newPassword.value !== confirmPassword.value) {
    error.value = '兩次輸入的新密碼不一致'
    return
  }
  loading.value = true
  try {
    await changePassword({ currentPassword: currentPassword.value, newPassword: newPassword.value })
    done.value = true
    currentPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-card">
    <div class="panel-head"><b>變更密碼</b><span>AUTH // PASSWORD</span></div>
    <div class="panel-body">
      <p class="hint">目前登入身分：{{ authState.user?.username }}</p>

      <div v-if="done" class="result">
        <p>密碼已經更新成功！</p>
        <button class="btn primary" @click="router.push('/')">返回首頁</button>
      </div>

      <form v-else @submit.prevent="onSubmit">
        <label class="field">
          目前密碼
          <input v-model="currentPassword" type="password" autocomplete="current-password" required />
        </label>
        <label class="field">
          新密碼
          <input v-model="newPassword" type="password" autocomplete="new-password" minlength="6" required />
        </label>
        <label class="field">
          確認新密碼
          <input v-model="confirmPassword" type="password" autocomplete="new-password" minlength="6" required />
        </label>
        <p v-if="error" class="error-box">{{ error }}</p>
        <button type="submit" class="btn primary" :disabled="loading">{{ loading ? '處理中…' : '更新密碼' }}</button>
      </form>
    </div>
  </div>
</template>
