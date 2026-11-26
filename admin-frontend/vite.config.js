import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 管理端部署在站点子路径 /Admin（http://114.132.164.19/Admin）
// base 必须带尾斜杠，保证路由、静态资源（js/css）都正确以 /Admin/ 前缀加载
export default defineConfig({
  base: '/Admin/',
  plugins: [vue()],
  server: {
    port: 5174,
    proxy: {
      // 开发时把 /api 代理到 Gateway（8080），与用户端共用同一网关
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
})
