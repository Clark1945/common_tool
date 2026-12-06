// 和後端 REST API 溝通的小封裝，開發模式透過 vite.config.js 的 proxy 轉發到後端(見 vite.config.js)

const STORAGE_KEY = 'twitterhub_token'

async function request(path, options = {}) {
  const token = localStorage.getItem(STORAGE_KEY)
  const headers = { ...(options.headers || {}) }
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }

  const res = await fetch(path, { ...options, headers })
  if (!res.ok) {
    let message = `API 錯誤 ${res.status}`
    try {
      const body = await res.json()
      if (body?.message) message = body.message
      else if (body?.errors?.length) message = body.errors.map((e) => e.defaultMessage).join('; ')
    } catch {
      // 回應不是 JSON，用預設訊息就好
    }
    throw new Error(message)
  }
  if (res.status === 204) return null
  const text = await res.text()
  return text ? JSON.parse(text) : null
}

function jsonBody(data) {
  return { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) }
}

// --- 告警(需要登入) ---

export function getAlerts() {
  return request('/api/alerts')
}

export function sendTestAlert() {
  return request('/api/alerts/test', { method: 'POST' })
}

// --- X 登入憑證(需要登入；token 只進不出) ---

export function getXCredential() {
  return request('/api/x-credential')
}

export function setXCredential(authToken) {
  return request('/api/x-credential', { method: 'PUT', ...jsonBody({ authToken }) })
}

export function clearXCredential() {
  return request('/api/x-credential', { method: 'DELETE' })
}

// --- 相簿(需要登入) ---

export function listCollections() {
  return request('/api/collections')
}

export function getCollection(slug) {
  return request(`/api/collections/${encodeURIComponent(slug)}`)
}

/** sort: newest = 發文時間新到舊(預設)、oldest = 舊到新。 */
export function listCollectionImages(slug, { page = 0, size = 40, sort = 'newest', q = '' } = {}) {
  return request(`/api/collections/${encodeURIComponent(slug)}/images?page=${page}&size=${size}&sort=${encodeURIComponent(sort)}&q=${encodeURIComponent(q)}`)
}

/** 貼文瀏覽模式：一則貼文一筆(含全部圖片與內文)。keyword 空 = 不限；q = 內文搜尋，空 = 不限。 */
export function listCollectionPosts(slug, { page = 0, size = 20, sort = 'newest', keyword = '', q = '' } = {}) {
  return request(`/api/collections/${encodeURIComponent(slug)}/posts?page=${page}&size=${size}&sort=${encodeURIComponent(sort)}&keyword=${encodeURIComponent(keyword)}&q=${encodeURIComponent(q)}`)
}

/** 跨相簿搜尋：用貼文內文找，一則貼文一筆，附相簿 slug 與名稱。 */
export function searchPosts(q, { page = 0, size = 20, sort = 'newest' } = {}) {
  return request(`/api/search?q=${encodeURIComponent(q)}&page=${page}&size=${size}&sort=${encodeURIComponent(sort)}`)
}

/** 立即同步(背景執行，第一次回補近兩年要幾分鐘)；full=true 重掃整個回溯期；已在同步中會回 409。 */
export function syncCollection(slug, full = false) {
  return request(`/api/collections/${encodeURIComponent(slug)}/sync?full=${full}`, { method: 'POST' })
}

// --- 追蹤組(需要登入；用推特的樣子瀏覽帳號貼文) ---

export function listFeeds() {
  return request('/api/feeds')
}

export function getFeed(slug) {
  return request(`/api/feeds/${encodeURIComponent(slug)}`)
}

/** account = 帳號(不含 @)，空 = 組內全部。 */
export function listFeedPosts(slug, { page = 0, size = 20, account = '' } = {}) {
  return request(`/api/feeds/${encodeURIComponent(slug)}/posts?page=${page}&size=${size}&account=${encodeURIComponent(account)}`)
}

export function syncFeed(slug) {
  return request(`/api/feeds/${encodeURIComponent(slug)}/sync`, { method: 'POST' })
}

// --- 離線英中字典(需要登入) ---

export function lookupWord(word) {
  return request(`/api/dict/${encodeURIComponent(word)}`)
}

// --- 圖片格式轉換(需要登入；後端用 cjxl / ffmpeg 轉，並驗證無損) ---

/** kind: 'jpg-to-jxl'(JPEG 無損轉碼，可還原成原本的 JPG) 或 'png-to-webp'(無損 WebP)。回傳轉好的檔案(Blob)。 */
export async function convertOnServer(kind, file) {
  const token = localStorage.getItem(STORAGE_KEY)
  const form = new FormData()
  form.append('file', file) // 不要手動設 Content-Type，瀏覽器會自己帶 multipart boundary
  const res = await fetch(`/api/tools/${kind}`, {
    method: 'POST',
    headers: token ? { Authorization: `Bearer ${token}` } : {},
    body: form,
  })
  if (!res.ok) {
    let message = res.status === 401 ? '請先登入才能用這個轉換' : `轉換失敗(${res.status})`
    try {
      const body = await res.json()
      if (body?.message) message = body.message
    } catch {
      // 回應不是 JSON，用預設訊息就好
    }
    throw new Error(message)
  }
  return res.blob()
}

// --- 登入 / 註冊 / 密碼 ---

export function login({ username, password }) {
  return request('/api/auth/login', { method: 'POST', ...jsonBody({ username, password }) })
}

export function register({ email, username, age, password }) {
  return request('/api/auth/register', { method: 'POST', ...jsonBody({ email, username, age, password }) })
}

export function fetchMe() {
  return request('/api/auth/me')
}

export function forgotPassword({ email }) {
  return request('/api/auth/forgot-password', { method: 'POST', ...jsonBody({ email }) })
}

export function resetPassword({ token, newPassword }) {
  return request('/api/auth/reset-password', { method: 'POST', ...jsonBody({ token, newPassword }) })
}

export function changePassword({ currentPassword, newPassword }) {
  return request('/api/auth/change-password', { method: 'POST', ...jsonBody({ currentPassword, newPassword }) })
}
