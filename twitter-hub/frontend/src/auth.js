// 簡單的登入狀態管理(沒有用 Pinia，狀態不多，用 Vue 的 reactive 就夠)
import { reactive, readonly } from 'vue'
import { fetchMe } from './api'

const STORAGE_KEY = 'twitterhub_token'

const state = reactive({
  token: localStorage.getItem(STORAGE_KEY) || '',
  user: null, // { id, username, email, age, createdAt }
  ready: false, // 是否已經確認過登入狀態(避免畫面閃爍)
})

function setToken(token) {
  state.token = token || ''
  if (token) {
    localStorage.setItem(STORAGE_KEY, token)
  } else {
    localStorage.removeItem(STORAGE_KEY)
  }
}

function logout() {
  setToken('')
  state.user = null
  // 同時清掉後端發的圖片用 cookie(失敗也沒關係，不影響登出)
  fetch('/api/auth/logout', { method: 'POST' }).catch(() => {})
}

/** app 啟動時呼叫一次：如果本機有存 token，驗證它還有不有效，順便拿目前使用者資料 */
async function init() {
  if (state.token) {
    try {
      state.user = await fetchMe()
    } catch (e) {
      // token 失效(過期/帳號被刪)，清掉重新登入
      logout()
    }
  }
  state.ready = true
}

function afterLogin({ token, username, email }) {
  setToken(token)
  state.user = { username, email }
}

export const authState = readonly(state)
export const authActions = { logout, init, afterLogin }
