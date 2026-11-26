<template>
  <div class="admin-shell">
    <!-- 动态背景：B 沉浸氛围版（低强度，不干扰阅读） -->
    <AtmosBg :intensity="route.name === 'bigscreen' ? 'full' : 'low'" />

    <!-- 资源熔断看门狗告警横幅：高并发压测把资源推到临界点时由 guard 服务点亮 -->
    <div v-if="guard.active" class="guard-banner" :class="'guard--' + guard.level">
      <span class="guard-ico">⚠️</span>
      <span class="guard-msg">{{ guard.message || '系统资源已到临界点：已自动停止高并发压测并清理缓存，主服务保持运行。' }}</span>
      <span class="guard-meta">内存可用 {{ guard.mem_available_mb }}MB · Swap {{ guard.swap_used_mb }}/{{ guard.swap_total_mb }}MB ({{ guard.swap_used_pct }}%) · 负载 {{ guard.load1 }}</span>
    </div>

    <header class="admin-header">
      <div class="brand">
        <div class="logo-icon"><span /></div>
        <div class="logo">物流 <i>·</i> <span>AI 智能客服</span></div>
        <span class="brand-tag">管理端</span>
      </div>
      <!-- 顶部选项卡：与用户端同一版式（纯文字 + 激活下划线） -->
      <nav class="top-nav" aria-label="管理端主导航">
        <button v-for="item in menu" :key="item.key" type="button"
                :class="{ active: route.name === item.key }"
                @click="goto(item)">
          <span class="label">{{ item.label }}</span>
        </button>
      </nav>
      <div class="header-right">
        <div class="user">
          <span class="avatar">{{ (me || 'A').charAt(0).toUpperCase() }}</span>
          <span class="name">{{ me || '管理员' }}</span>
        </div>
        <el-button class="logout-btn" text @click="logout">退出登录</el-button>
      </div>
    </header>

    <div class="admin-body">
      <main class="admin-content">
        <router-view />
      </main>
    </div>

    <!-- 底部信息条：与用户端同一版式 -->
    <footer class="admin-footer">
      <div class="footer-main">
        <span class="f-brand">可信物流 AI 平台</span>
        <span class="f-bar" />
        <span class="f-item"><i class="f-ring" />数据加密传输</span>
        <span class="f-bar" />
        <span class="f-item"><i class="f-ring" />权限分级管控</span>
        <span class="f-bar" />
        <span class="f-item"><i class="f-ring" />全链路可追溯</span>
        <span class="f-bar" />
        <span class="f-item"><i class="f-ring" />7×24 小时服务</span>
      </div>
      <div class="footer-meta">
        <span>© 2026 物流 · AI 智能客服 · 管理端</span>
        <span class="f-bar" />
        <span>数据实时同步</span>
      </div>
    </footer>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { clearAdminSession, getAdminUser, getAdminRoles } from '../auth'
import { adminApi } from '../api'
import AtmosBg from '../components/AtmosBg.vue'

const route = useRoute()
const router = useRouter()
const me = computed(() => getAdminUser())

// 资源熔断看门狗状态：轮询 /guard_status.json（由服务器 guard 服务经 nginx 暴露）
const guard = ref({ active: false, level: 'ok', message: '', mem_available_mb: 0, swap_used_mb: 0, swap_total_mb: 0, swap_used_pct: 0, load1: 0 })
let guardTimer = null
async function loadGuard() {
  try {
    const r = await fetch('/guard_status.json', { cache: 'no-store' })
    if (r.ok) {
      const d = await r.json()
      guard.value = { ...guard.value, ...d }
    }
  } catch (_) { /* 看门狗未起时不打扰 */ }
}
onMounted(() => { loadGuard(); guardTimer = setInterval(loadGuard, 3000) })
onBeforeUnmount(() => { if (guardTimer) clearInterval(guardTimer) })

const menu = [
  { key: 'bigscreen', label: '可视化大屏', path: '/bigscreen' },
  { key: 'kb', label: '知识库管理', path: '/kb' },
  { key: 'orders', label: '订单管理', path: '/orders' },
  { key: 'waybills', label: '运单管理', path: '/waybills' },
  { key: 'payments', label: '支付管理', path: '/payments' },
  { key: 'notifications', label: '通知记录', path: '/notifications' },
  { key: 'tickets', label: '工单管理', path: '/tickets' },
  { key: 'simulator', label: '模拟数据', path: '/simulator' }
]

function goto(item) { router.push(item.path) }

function logout() {
  // 服务端吊销当前 admin token（#134）：best-effort，失败也不阻塞本地清理
  try { adminApi.adminLogout() } catch (_) {}
  clearAdminSession()
  router.replace('/login')
}
</script>

<style scoped>
.admin-shell { min-height: 100vh; position: relative; display: flex; flex-direction: column;
  background: radial-gradient(ellipse at top, #0c1230 0%, transparent 60%), radial-gradient(ellipse at bottom right, #1a0e3a 0%, transparent 60%), var(--bg-0); color: var(--text); }
/* B 沉浸氛围版动态背景由 AtmosBg 组件提供，原 admin-grid 已移除 */
.admin-header { position: relative; z-index: 3; height: 72px; flex: 0 0 auto; display: flex; align-items: center; justify-content: space-between; padding: 0 28px;
  background: linear-gradient(180deg, rgba(7,11,24,0.94), rgba(8,12,26,0.55));
  backdrop-filter: blur(16px) saturate(130%); -webkit-backdrop-filter: blur(16px) saturate(130%);
  border-bottom: 1px solid rgba(150,185,235,0.14); box-shadow: 0 10px 40px rgba(0,0,0,0.45); }
.admin-header::after { content: ''; position: absolute; left: 0; right: 0; bottom: -1px; height: 1px;
  background: linear-gradient(90deg, transparent, rgba(56,189,248,0.55) 38%, rgba(99,102,241,0.5) 62%, transparent); opacity: 0.7; }
.brand { display: flex; align-items: center; gap: 13px; flex: 0 0 auto; }
.logo-icon { width: 34px; height: 34px; display: grid; place-items: center;
  background: linear-gradient(135deg, rgba(56,189,248,0.18), rgba(99,102,241,0.16)); border: 1px solid rgba(160,200,255,0.30); border-radius: 9px;
  box-shadow: 0 0 18px rgba(56,189,248,0.22), inset 0 1px 0 rgba(255,255,255,0.16); }
.logo-icon span { width: 10px; height: 10px; border-radius: 2px; transform: rotate(45deg);
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2)); box-shadow: 0 0 10px rgba(56,189,248,0.85); }
.logo { font-family: var(--font-display); font-size: 17px; font-weight: 600; color: #f2f6ff; letter-spacing: 5px;
  text-shadow: 0 0 20px rgba(140,190,255,0.28); }
.logo i { font-style: normal; color: var(--text-3); margin: 0 1px; }
.logo span { background: linear-gradient(115deg, #ffffff 0%, #a9d8ff 48%, #9fb3ff 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent; }
.brand-tag { margin-left: 2px; padding: 2px 9px; border-radius: 999px; font-size: 10.5px; letter-spacing: 2px;
  color: #ffd9a0; background: rgba(245,158,11,0.14); border: 1px solid rgba(245,158,11,0.38); }
/* 顶部选项卡：与用户端同一版式 —— 纯文字 + 激活下划线 */
.top-nav { display: flex; align-items: center; gap: 4px; margin: 0 20px; padding: 0;
  border: 0; background: none; overflow-x: auto; scrollbar-width: none; }
.top-nav::-webkit-scrollbar { display: none; }
.top-nav button { position: relative; display: flex; align-items: center; gap: 6px; padding: 10px 15px 12px;
  font-size: 13.5px; font-family: inherit; letter-spacing: 1.4px; color: var(--text-2); cursor: pointer; white-space: nowrap;
  background: none; border: 0; border-radius: 8px 8px 0 0; transition: color .22s ease, background .22s ease; }
.top-nav button:hover { color: #fff; background: rgba(120,190,255,0.06); }
.top-nav button.active { color: #fff; font-weight: 600; }
.top-nav button::after { content: ''; position: absolute; left: 50%; bottom: 2px; width: 0; height: 2px; border-radius: 2px;
  background: linear-gradient(90deg, rgba(56,189,248,0.95), rgba(99,102,241,0.95));
  transform: translateX(-50%); opacity: 0; transition: width .28s cubic-bezier(.34,1.2,.64,1), opacity .22s ease; }
.top-nav button.active::after { width: calc(100% - 24px); opacity: 1; box-shadow: 0 0 12px rgba(56,189,248,0.75); }
.top-nav button .label { letter-spacing: 1.4px; }
.header-right { display: flex; align-items: center; gap: 18px; }
.user { display: flex; align-items: center; gap: 8px; padding: 4px 12px 4px 4px; border-radius: 999px; background: rgba(255,255,255,0.04); border: 1px solid var(--line); }
.avatar { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; background: linear-gradient(135deg, var(--accent-1), var(--accent-2)); color: #fff; font-weight: 700; font-size: 13px; }
.user .name { font-size: 13px; color: var(--text); }
.logout-btn { color: var(--text-2) !important; }
.logout-btn:hover { color: #fff !important; }
.admin-body { position: relative; z-index: 1; flex: 1 1 auto; display: flex; min-height: 0; }
.admin-content { flex: 1; padding: 22px 26px 24px; overflow: auto; }

/* ============ 底部信息条（与用户端一致） ============ */
.admin-footer { position: relative; z-index: 2; flex: 0 0 auto;
  display: flex; align-items: center; justify-content: space-between; gap: 20px; padding: 13px 28px;
  background: linear-gradient(0deg, rgba(6,9,20,0.95), rgba(8,12,26,0.58));
  border-top: 1px solid rgba(150,185,235,0.13);
  backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px);
  font-size: 11.5px; color: var(--text-3); letter-spacing: 1.4px; }
.admin-footer::before { content: ''; position: absolute; left: 0; right: 0; top: -1px; height: 1px;
  background: linear-gradient(90deg, transparent, rgba(56,189,248,0.42) 40%, rgba(99,102,241,0.34) 62%, transparent); opacity: 0.65; }
.footer-main, .footer-meta { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; }
.f-brand { font-family: var(--font-display); font-size: 12.5px; color: #cfe0ff; letter-spacing: 3px;
  text-shadow: 0 0 16px rgba(120,180,255,0.25); }
.f-item { display: inline-flex; align-items: center; gap: 7px; white-space: nowrap; }
.f-ring { width: 13px; height: 13px; border-radius: 50%; border: 1px solid rgba(150,190,240,0.42); position: relative; flex: 0 0 auto; }
.f-ring::after { content: ''; position: absolute; inset: 3.5px; border-radius: 50%;
  background: rgba(120,200,255,0.75); box-shadow: 0 0 7px rgba(56,189,248,0.85); }
.f-bar { width: 1px; height: 12px; background: rgba(150,185,235,0.22); flex: 0 0 auto; }
.footer-meta { color: var(--text-3); font-variant-numeric: tabular-nums; }
@media (max-width: 1100px) { .admin-footer { flex-direction: column; gap: 8px; align-items: flex-start; } }
.fade-slide-enter-active, .fade-slide-leave-active { transition: opacity .25s ease, transform .25s ease; }
.fade-slide-enter-from { opacity: 0; transform: translateY(8px); }
.fade-slide-leave-to { opacity: 0; transform: translateY(-8px); }

/* 资源熔断看门狗告警横幅 */
.guard-banner { position: relative; z-index: 6; display: flex; align-items: center; gap: 12px; padding: 10px 24px;
  font-size: 13px; font-weight: 600; color: #fff; letter-spacing: .3px;
  background: linear-gradient(90deg, rgba(239,68,68,0.95), rgba(220,38,38,0.95));
  border-bottom: 1px solid rgba(255,255,255,0.25);
  box-shadow: 0 4px 18px rgba(239,68,68,0.35); animation: guard-pulse 1.6s ease-in-out infinite; }
.guard-banner.guard--warning { background: linear-gradient(90deg, rgba(245,158,11,0.95), rgba(217,119,6,0.95)); box-shadow: 0 4px 18px rgba(245,158,11,0.3); }
.guard-ico { font-size: 16px; }
.guard-msg { flex: 1; }
.guard-meta { font-size: 12px; font-weight: 500; opacity: .92; white-space: nowrap; }
@keyframes guard-pulse { 0%,100% { box-shadow: 0 4px 18px rgba(239,68,68,0.35); } 50% { box-shadow: 0 4px 26px rgba(239,68,68,0.6); } }
</style>
