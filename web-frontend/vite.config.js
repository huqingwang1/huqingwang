import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发时把 /api 代理到 Gateway（8080），由 Gateway 统一鉴权与路由
export default defineConfig({
  // 用户端部署在站点根路径（http://114.132.164.19/）
  base: '/',
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
