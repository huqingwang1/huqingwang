<template>
  <div class="notify">
    <section class="card">
      <div class="card-head">
        <div class="head-left">
          <div class="card-title">通知中心</div>
          <div class="card-sub">物流轨迹变更、支付与退款进度主动通知</div>
        </div>
        <div class="head-right">
          <el-badge :value="unread" :hidden="unread === 0" :max="99" type="danger">
            <span class="unread-label">未读</span>
          </el-badge>
          <el-button class="ghost-btn" size="small" :disabled="unread === 0" @click="readAll">全部已读</el-button>
          <el-button
            class="ops-btn"
            :class="{ 'is-active': loading }"
            :loading="loading"
            size="small"
            @click="refresh"
          >
            <span v-if="!loading" class="ops-btn__icon">↻</span>
            刷 新
          </el-button>
        </div>
      </div>

      <div class="list">
        <div v-for="n in list" :key="n.id"
             :class="['item', { unread: !n.readAt }]"
             @click="open(n)">
          <div class="dot" :class="{ on: !n.readAt }" />
          <div class="item-body">
            <div class="item-top">
              <span v-if="n.title" class="stage" :class="stageClass(n)">
                <span class="stage-icon">{{ stageIcon(n) }}</span>{{ n.title }}
              </span>
              <span v-else class="channel" :class="n.status === 'FAILED' ? 'fail' : ''">
                {{ n.channel === 'IN_APP' ? '站内信' : (n.channel || '通知') }}
              </span>
              <span class="express" v-if="n.expressNo">📦 {{ n.expressNo }}</span>
              <span class="express" v-if="n.orderNo">🧾 {{ shortNo(n.orderNo) }}</span>
              <span class="time">{{ fmt(n.createdAt) }}</span>
              <span v-if="!n.readAt" class="badge">未读</span>
            </div>
            <div v-if="n.location" class="loc">
              <span class="loc-icon">📍</span>{{ n.location }}
            </div>
            <div class="content" :class="{ collapsed: n.id !== activeId && n.content && n.content.length > 80 }">
              {{ n.content }}
            </div>
            <div v-if="n.expressNo && !isMoneyNotice(n)" class="jump" @click.stop="goTrack(n)">
              查看完整物流轨迹 →
            </div>
            <div v-if="isMoneyNotice(n)" class="jump" @click.stop="goRefundQuery(n)">
              咨询 AI 支付/退款状态 →
            </div>
          </div>
        </div>

        <el-empty v-if="!loading && !list.length" description="暂无通知" />
        <div v-if="loading" class="loading-tip">加载中…</div>
      </div>
    </section>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const list = ref([])
const unread = ref(0)
const loading = ref(false)
const activeId = ref(null)
let timer = null

// 状态码 → 徽章配色 / 图标（前端兜底，兼容历史数据没有 logisticsStatus 的情况）
const STAGE_META = {
  CREATED:   { cls: 's-create', icon: '📝' },
  COLLECTED: { cls: 's-collect', icon: '📦' },
  TRANSPORT: { cls: 's-transit', icon: '🚚' },
  DISPATCH:  { cls: 's-dispatch', icon: '🛵' },
  SIGNED:    { cls: 's-signed', icon: '✅' },
  EXCEPTION: { cls: 's-except', icon: '⚠️' },
  // 资金类通知（payment-service 经后端 /notifications/_push 写入）
  PAYMENT:   { cls: 's-pay', icon: '💳' },
  REFUND:    { cls: 's-refund', icon: '💰' },
}

// 「查退款状态」的跳转事件：用户在通知中心看到退款消息，点进去能直达 AI 对话
const GOTO_REFUND = 'goto-refund'

// 老数据 content 形如「【COLLECTED】」或「【已揽收】...」，从中反推状态
const CN2CODE = {
  已下单: 'CREATED', 已揽收: 'COLLECTED', 运输中: 'TRANSPORT',
  派送中: 'DISPATCH', 已签收: 'SIGNED', 异常: 'EXCEPTION',
}

function stageClass(n) {
  return (STAGE_META[statusOf(n)] || {}).cls || 's-create'
}
function stageIcon(n) {
  return (STAGE_META[statusOf(n)] || {}).icon || '🔔'
}
function statusOf(n) {
  // 后端已给 bizType 时优先用它（LOGISTICS/PAYMENT/REFUND），
  // 它比 logisticsStatus 更可靠 —— 支付/退款通知没有物流状态码
  if (n.bizType === 'PAYMENT') return 'PAYMENT'
  if (n.bizType === 'REFUND') return 'REFUND'
  if (n.logisticsStatus) return n.logisticsStatus
  const m = /【\s*([A-Za-z]+)\s*】/.exec(n.content || '')
  if (m) return m[1].toUpperCase()
  const t = n.title || ''
  for (const [cn, code] of Object.entries(CN2CODE)) {
    if (t.includes(cn) || (n.content || '').includes(`【${cn}】`)) return code
  }
  return ''
}

// 资金类通知（支付/退款）→ 点「查看详情」跳 AI 对话，让 AI 直接播报真实状态
function isMoneyNotice(n) {
  const s = statusOf(n)
  return s === 'PAYMENT' || s === 'REFUND'
}

async function load() {
  loading.value = true
  try {
    const r = await api.myNotifications(50)
    list.value = (r.data || []).map((n) => ({ ...n }))
  } catch (e) {
    ElMessage.error('加载通知失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

async function loadUnread() {
  try {
    const r = await api.unreadCount()
    unread.value = (r.data && r.data.unread) || 0
  } catch (_) {}
}

function refresh() { load(); loadUnread() }

// 与 App.vue 侧栏角标共享：每次改变未读数都同步通知 App.vue 立即重拉一次，
// 避免"已点全部已读却要等 30 秒轮询才看到角标消失"。
function emitUnreadChanged() {
  try { window.dispatchEvent(new Event('app:refresh-unread')) } catch (_) {}
}

async function open(n) {
  activeId.value = n.id
  if (!n.readAt) {
    try {
      const r = await api.markRead(n.id)
      if (r.data && r.data.readAt) n.readAt = r.data.readAt
      else n.readAt = 'read'
      unread.value = Math.max(0, unread.value - 1)
      emitUnreadChanged()
    } catch (_) {}
  }
}

async function readAll() {
  try {
    await api.markAllRead()
    list.value.forEach((n) => { if (!n.readAt) n.readAt = 'read' })
    unread.value = 0
    emitUnreadChanged()
    ElMessage.success('已全部标记为已读')
  } catch (e) {
    ElMessage.error('操作失败：' + (e.response?.data?.message || e.message))
  }
}

function fmt(s) {
  if (!s) return ''
  // LocalDateTime ISO: 2026-08-12T09:30:00 → 2026-08-12 09:30
  return String(s).replace('T', ' ').slice(0, 16)
}

// 跳到「快递查询」页并自动带单号查询（TrackView 读取 prefill_track）
function goTrack(n) {
  if (!n.expressNo) return
  localStorage.setItem('prefill_track', n.expressNo)
  window.dispatchEvent(new Event('goto-track'))
}

// 资金类通知：跳到 AI 对话并自动发问该订单的支付/退款状态。
// 为什么走 AI 而不是前端直接展示：AI 会实时调 payment-service 拿最新流水，
// 通知里的文案是事件发生那一刻的快照，可能已经过期（比如审核中→已退款）。
function goRefundQuery(n) {
  const no = n.orderNo || n.expressNo || ''
  if (no) localStorage.setItem('prefill_chat', `查一下订单 ${no} 的退款状态`)
  else localStorage.setItem('prefill_chat', '我的退款到账了吗')
  window.dispatchEvent(new Event(GOTO_REFUND))
}

// 订单号很长（ORD-uuid），通知列表里只展示尾部便于识别
function shortNo(no) {
  const s = String(no || '')
  return s.length > 16 ? '…' + s.slice(-12) : s
}

onMounted(() => { load(); loadUnread(); timer = setInterval(loadUnread, 30000) })
onBeforeUnmount(() => { if (timer) clearInterval(timer) })
</script>

<style scoped>
.notify { padding: 4px; }
.card {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
  min-height: calc(100vh - 160px);
}
.card-head {
  display: flex; align-items: center; justify-content: space-between;
  margin-bottom: 18px; padding-bottom: 14px; border-bottom: 1px solid rgba(56,189,248,0.12);
}
.card-title { color: #fff; font-size: 16px; font-weight: 600; letter-spacing: 1px; }
.card-sub { color: var(--text-3); font-size: 12px; margin-top: 4px; }
.head-right { display: flex; align-items: center; gap: 10px; }
.unread-label {
  display: inline-block; padding: 4px 12px; border-radius: 999px;
  background: rgba(255,255,255,0.06); border: 1px solid rgba(56,189,248,0.2);
  color: var(--text-2); font-size: 12px;
}
.ghost-btn {
  background: rgba(255,255,255,0.05) !important;
  border: 1px solid rgba(56,189,248,0.2) !important;
  color: var(--text) !important; letter-spacing: 1px;
}

.list { display: flex; flex-direction: column; gap: 10px; }
.item {
  display: flex; gap: 12px; align-items: flex-start;
  padding: 14px 16px; border-radius: 12px; cursor: pointer;
  background: rgba(8,12,28,0.45);
  border: 1px solid rgba(56,189,248,0.08);
  transition: background .2s ease, border-color .2s ease, transform .15s ease;
}
.item:hover { background: rgba(56,189,248,0.06); transform: translateY(-1px); }
.item.unread { border-color: rgba(248,113,113,0.35); background: rgba(248,113,113,0.05); }
.dot { width: 9px; height: 9px; border-radius: 50%; margin-top: 6px; flex-shrink: 0; background: var(--text-3); }
.dot.on { background: #f87171; box-shadow: 0 0 0 4px rgba(248,113,113,0.18); }

.item-body { flex: 1; min-width: 0; }
.item-top { display: flex; align-items: center; gap: 10px; margin-bottom: 6px; flex-wrap: wrap; }
.channel {
  font-size: 11px; letter-spacing: 1px; padding: 2px 8px; border-radius: 6px;
  background: rgba(56,189,248,0.15); color: var(--accent-1);
}
.channel.fail { background: rgba(248,113,113,0.15); color: #f87171; }
.express { font-size: 12px; color: var(--text-2); }
.time { font-size: 12px; color: var(--text-3); margin-left: auto; }
.badge {
  font-size: 11px; padding: 1px 8px; border-radius: 999px;
  background: #f87171; color: #fff; letter-spacing: 1px;
}
.content { color: #e2e8f0; font-size: 14px; line-height: 1.6; white-space: pre-wrap; }
.content.collapsed { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }

/* 物流状态徽章 */
.stage {
  display: inline-flex; align-items: center; gap: 4px;
  font-size: 11px; letter-spacing: 1px; padding: 2px 9px; border-radius: 6px;
  font-weight: 600;
}
.stage-icon { font-size: 12px; }
.s-create   { background: rgba(148,163,184,0.18); color: #cbd5e1; }
.s-collect  { background: rgba(56,189,248,0.18);  color: #7dd3fc; }
.s-transit  { background: rgba(59,130,246,0.2);   color: #93c5fd; }
.s-dispatch { background: rgba(168,85,247,0.2);   color: #d8b4fe; }
.s-signed   { background: rgba(34,197,94,0.2);    color: #86efac; }
.s-except   { background: rgba(248,113,113,0.2);  color: #fca5a5; }
.s-pay      { background: rgba(52,211,153,0.2);  color: #6ee7b7; }
.s-refund   { background: rgba(251,191,36,0.2);  color: #fcd34d; }

/* 地点行 */
.loc {
  display: flex; align-items: center; gap: 5px;
  font-size: 12.5px; color: var(--accent-1); margin: 0 0 6px;
}
.loc-icon { font-size: 12px; }

/* 跳转轨迹 */
.jump {
  margin-top: 8px; font-size: 12.5px; color: var(--accent-1);
  cursor: pointer; display: inline-block; letter-spacing: 0.5px;
  transition: color .2s ease, transform .15s ease;
}
.jump:hover { color: var(--accent-2); transform: translateX(3px); }

.loading-tip { text-align: center; color: var(--text-3); font-size: 13px; padding: 16px; }
</style>
