import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      // 開發模式下把 API 與媒體檔案請求轉給後端(Spring Boot, 預設 8080)
      '/api': 'http://localhost:8081',
      '/media': 'http://localhost:8081',
    },
  },
})
