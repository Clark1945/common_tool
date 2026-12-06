import { createApp } from 'vue'
import './style.css'
import App from './App.vue'
import router from './router'
import { authActions } from './auth'

const app = createApp(App)
app.use(router)

// 啟動時先確認本機有沒有存有效的登入 token，確認完才掛載，避免畫面先閃一下「未登入」
authActions.init().finally(() => {
  app.mount('#app')
  // 通知 index.html 的開頁載入動畫：頁面準備好了，可以淡出
  if (typeof window.__bootReady === 'function') window.__bootReady()
})
