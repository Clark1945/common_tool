<script setup>
import { useRouter } from 'vue-router'
import { authState, authActions } from './auth'

const router = useRouter()

function onLogout() {
  authActions.logout()
  router.push('/login')
}
</script>

<template>
  <!-- 背景裝飾：頂部黃色 V 形、點陣、棋盤格、兩側導軌與十字準星(窄螢幕自動隱藏) -->
  <div class="bg" aria-hidden="true">
    <span class="checker l"></span>
    <span class="checker r"></span>
    <span class="rail"></span>
    <span class="rail r"></span>
    <span class="cross" style="left: calc(50% - var(--col) / 2 - 36px); top: 380px"></span>
    <span class="cross" style="left: calc(50% + var(--col) / 2 + 36px); top: 760px"></span>
    <span class="tag-v" style="left: calc(50% - var(--col) / 2 - 70px); top: 460px">TH-01 // PRIVATE ARCHIVE</span>
    <span class="tag-v" style="right: calc(50% - var(--col) / 2 - 70px); top: 520px">LOCAL ONLY // NOT FOR PUBLIC</span>
  </div>

  <div class="col">
    <header class="topbar">
      <router-link to="/collections" class="mark">
        <svg viewBox="0 0 32 32" aria-hidden="true">
          <rect x="2" y="2" width="28" height="28" fill="none" stroke="#141414" stroke-width="4" />
          <rect x="11" y="11" width="10" height="10" fill="#141414" />
        </svg>
        <b>Twitter Hub</b>
      </router-link>

      <nav class="nav">
        <router-link to="/collections">相簿</router-link>
        <router-link to="/search">搜尋</router-link>
        <router-link to="/feeds">追蹤組</router-link>
        <router-link to="/tools/compress">壓縮圖片</router-link>
      </nav>

      <div v-if="authState.ready" class="auth-area">
        <template v-if="authState.user">
          <router-link to="/settings" class="who" title="X 憑證與告警信">設定</router-link>
          <router-link to="/change-password" class="who" title="變更密碼">{{ authState.user.username }}</router-link>
          <button class="btn small" @click="onLogout">登出</button>
        </template>
        <router-link v-else to="/login" class="btn small primary">登入</router-link>
      </div>
      <span v-else class="unit">TH-01</span>
    </header>

    <router-view />

    <footer class="foot">
      <span class="slashes">/// /// /// /// /// ///</span>
      <small>PRIVATE ARCHIVE · 只給自己看 · 圖片與貼文皆來自官方公開帳號，請勿轉載</small>
    </footer>
  </div>
</template>
