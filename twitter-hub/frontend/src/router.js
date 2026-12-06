import { createRouter, createWebHistory } from 'vue-router'
import LoginView from './views/LoginView.vue'
import RegisterView from './views/RegisterView.vue'
import ForgotPasswordView from './views/ForgotPasswordView.vue'
import ResetPasswordView from './views/ResetPasswordView.vue'
import ChangePasswordView from './views/ChangePasswordView.vue'
import SettingsView from './views/SettingsView.vue'
import CollectionListView from './views/CollectionListView.vue'
import CollectionView from './views/CollectionView.vue'
import CollectionPostsView from './views/CollectionPostsView.vue'
import SearchView from './views/SearchView.vue'
import FeedListView from './views/FeedListView.vue'
import FeedView from './views/FeedView.vue'
import ImageCompressView from './views/ImageCompressView.vue'

// 相簿頁自己會檢查登入(沒登入顯示請先登入)；之後要統一鎖起來的話，
// 在對應 route 加 meta: { requiresAuth: true }，並在 main.js 加 router.beforeEach 判斷即可。
const routes = [
  { path: '/', redirect: '/collections' },
  { path: '/login', component: LoginView },
  { path: '/register', component: RegisterView },
  { path: '/forgot-password', component: ForgotPasswordView },
  { path: '/reset-password', component: ResetPasswordView },
  { path: '/change-password', component: ChangePasswordView },
  { path: '/settings', component: SettingsView },
  { path: '/collections', component: CollectionListView },
  { path: '/collections/:slug', component: CollectionView },
  { path: '/collections/:slug/posts', component: CollectionPostsView },
  { path: '/search', component: SearchView },
  { path: '/feeds', component: FeedListView },
  { path: '/feeds/:slug', component: FeedView },
  { path: '/tools/compress', component: ImageCompressView },
]

export default createRouter({
  history: createWebHistory(),
  routes,
})
