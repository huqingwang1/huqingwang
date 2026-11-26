import { createRouter, createWebHistory } from 'vue-router'
import { isAdminLoggedIn } from '../auth'

// 管理端完全独立部署在 /Admin 子路径下，history base 必须一致
const router = createRouter({
  history: createWebHistory('/Admin/'),
  routes: [
    { path: '/login', name: 'login', component: () => import('../views/AdminLogin.vue'), meta: { public: true } },
    {
      path: '/',
      component: () => import('../views/AdminLayout.vue'),
      redirect: '/bigscreen',
      children: [
        // 「数据看板」已并入可视化大屏，旧地址做兼容跳转
        { path: 'dashboard', redirect: '/bigscreen' },
        { path: 'bigscreen', name: 'bigscreen', component: () => import('../views/BigScreen.vue'), meta: { title: '可视化大屏' } },
        { path: 'kb', name: 'kb', component: () => import('../views/KbManage.vue'), meta: { title: '知识库管理' } },
        { path: 'orders', name: 'orders', component: () => import('../views/OrderManage.vue'), meta: { title: '订单管理' } },
        { path: 'waybills', name: 'waybills', component: () => import('../views/WaybillManage.vue'), meta: { title: '运单管理' } },
        { path: 'payments', name: 'payments', component: () => import('../views/PaymentManage.vue'), meta: { title: '支付管理' } },
        { path: 'notifications', name: 'notifications', component: () => import('../views/NotificationView.vue'), meta: { title: '通知记录' } },
        { path: 'tickets', name: 'tickets', component: () => import('../views/TicketManage.vue'), meta: { title: '工单管理' } },
        { path: 'simulator', name: 'simulator', component: () => import('../views/SimulatorManage.vue'), meta: { title: '模拟数据' } }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/bigscreen' }
  ]
})

// 全局守卫：仅校验「管理端专用」token（admin-token），与用户端 token 完全隔离
router.beforeEach((to) => {
  if (to.meta.public) return true
  if (!isAdminLoggedIn()) return { name: 'login', query: { redirect: to.fullPath } }
  return true
})

export default router
