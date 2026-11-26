<template>
  <!-- 可视化大屏（用户端 · 仅本人数据）—— 版式对标「夜行货运 · 长曝光光轨」设计稿 -->
  <div class="bs">
    <!-- 图标精灵：线性描边图标，替代原 emoji，统一质感 -->
    <svg class="bs-sprite" aria-hidden="true" focusable="false">
      <symbol id="kpi-box" viewBox="0 0 24 24"><path d="M12 3.6l7 3.9v9L12 20.4l-7-3.9v-9z"/><path d="M5 7.5l7 3.9 7-3.9"/><path d="M12 11.4v9"/></symbol>
      <symbol id="kpi-truck" viewBox="0 0 24 24"><path d="M2.8 7.2h10.4v9.2H2.8z"/><path d="M13.2 10.2h3.9l3.1 3.1v3.1h-7z"/><circle cx="7" cy="18.2" r="1.5"/><circle cx="16.8" cy="18.2" r="1.5"/></symbol>
      <symbol id="kpi-check" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.6"/><path d="M8.2 12.2l2.6 2.6 5-5.2"/></symbol>
      <symbol id="kpi-alert" viewBox="0 0 24 24"><path d="M12 4.2l8.6 15.6H3.4z"/><path d="M12 10v4.2"/><circle cx="12" cy="17.2" r=".9"/></symbol>
      <symbol id="kpi-wallet" viewBox="0 0 24 24"><rect x="3.2" y="6.8" width="17.6" height="11.6" rx="2.4"/><path d="M3.2 11.2h17.6"/><circle cx="16.4" cy="14.8" r="1.1"/></symbol>
      <symbol id="kpi-bell" viewBox="0 0 24 24"><path d="M17.6 16.4H6.4l1.7-2.6V9.6a4.3 4.3 0 018.6 0v4.2z"/><path d="M10.2 19.2a2 2 0 003.6 0"/></symbol>
      <symbol id="kpi-trend" viewBox="0 0 24 24"><path d="M3.4 16.6l5.6-5.6 3.6 3.6 7.4-7.4"/><path d="M15.4 7.2h5.2v5.2"/></symbol>
      <symbol id="kpi-signal" viewBox="0 0 24 24"><path d="M4.4 18.6v-4"/><path d="M9.4 18.6v-7.2"/><path d="M14.4 18.6V8"/><path d="M19.4 18.6V4.6"/></symbol>
      <symbol id="kpi-bridge" viewBox="0 0 24 24"><path d="M2.6 18.4V13a9.4 9.4 0 0118.8 0v5.4"/><path d="M2.6 13h18.8"/><path d="M8 18.4V13"/><path d="M16 18.4V13"/><path d="M12 3.6v9.4"/></symbol>
    </svg>
    <div class="bs-panel">
      <!-- 面板头：对标参考图 LIVE FREIGHT DASHBOARD 的衬线大字标题 -->
      <header class="bs-head">
        <div class="bs-title">
          <div class="bs-title__main">实时货运监控台</div>
          <div class="bs-title__sub">夜间模式 · 我的货运实时数据流</div>
        </div>
        <div class="bs-head-right">
          <div class="bs-range" role="group" aria-label="时间范围">
            <button v-for="r in ranges" :key="r.key" type="button"
                    :class="['rg', { on: range === r.key }]"
                    :aria-pressed="range === r.key"
                    @click="range = r.key">{{ r.label }}</button>
          </div>
          <span class="live-dot" /><span class="live-text">实时</span>
          <span class="bs-updated">{{ updatedText }}</span>
        </div>
      </header>

      <div class="bs-grid">
        <!-- 左：KPI 卡片区（2 行 × 3 列） -->
        <section class="bs-kpis">
          <div v-for="(k, ki) in kpis" :key="k.label" class="kpi kpi--clickable"
               :style="{ animationDelay: (ki * 55) + 'ms' }"
               @click="openKpi(k)">
            <div class="kpi__top">
              <span class="kpi__icon"><svg viewBox="0 0 24 24" aria-hidden="true"><use :href="'#' + k.icon" /></svg></span>
              <span class="kpi__trend" :class="k.trendCls">{{ k.trend }}</span>
            </div>
            <div class="kpi__num"><span class="kpi__val">{{ display[k.label] ?? k.value }}</span><span v-if="k.unit" class="kpi__unit">{{ k.unit }}</span></div>
            <div class="kpi__label">{{ k.label }}</div>
            <div class="kpi__more">查看明细 ›</div>
            <!-- 有真实序列的画带面积 sparkline，否则画占比条（均为真实数据派生） -->
            <svg v-if="k.spark" class="kpi__spark" viewBox="0 0 100 28" preserveAspectRatio="none">
              <defs>
                <linearGradient id="sparkGrad" x1="0" y1="0" x2="1" y2="0">
                  <stop offset="0" stop-color="#38bdf8" /><stop offset="1" stop-color="#a78bfa" />
                </linearGradient>
                <linearGradient id="sparkArea" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0" stop-color="#38bdf8" stop-opacity="0.28" />
                  <stop offset="1" stop-color="#38bdf8" stop-opacity="0" />
                </linearGradient>
              </defs>
              <polygon :points="areaOf(k.spark)" fill="url(#sparkArea)" />
              <polyline :points="k.spark" fill="none" stroke="url(#sparkGrad)" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
              <circle :cx="lastX(k.spark)" :cy="lastY(k.spark)" r="2.2" fill="#7dd3fc" class="spark-end" />
            </svg>
            <div v-else class="kpi__bar"><div class="kpi__bar-fill" :style="{ width: k.ratio + '%', background: k.color }" /></div>
          </div>
        </section>

        <!-- 右：运单实时表（本人运单 + 真实进度） -->
        <section class="bs-table-card">
          <div class="bs-card-head">
            <span class="bs-card-title">我的运单 · 实时进度（{{ rangeLabel }}）</span>
            <span class="bs-card-sub">{{ scopedOrders.length }} 票</span>
          </div>
          <div class="tbl-wrap">
            <!-- 表头独立于滚动区：与表体共用 colgroup，列宽永远对齐，且不会被滚动行穿透 -->
            <div class="tbl-head">
              <table class="bs-table bs-table--head">
                <colgroup><col class="c-no" /><col class="c-mid" /><col class="c-mid" /><col class="c-prog" /></colgroup>
                <thead><tr><th>运单号</th><th>收件人</th><th>状态</th><th>进度</th></tr></thead>
              </table>
            </div>
            <div ref="tblScrollRef" class="tbl-scroll" @mouseenter="autoScrollOn = false" @mouseleave="autoScrollOn = true">
              <table class="bs-table">
                <colgroup><col class="c-no" /><col class="c-mid" /><col class="c-mid" /><col class="c-prog" /></colgroup>
                <tbody>
                  <tr v-for="r in rows" :key="r.key" class="tr--clickable" @click="openRow(r)">
                    <td class="mono">{{ r.no }}</td>
                    <td>{{ r.receiver }}</td>
                    <td><span class="st" :class="r.statusCls">{{ r.statusText }}</span></td>
                    <td class="td-progress">
                      <div class="prog"><div class="prog__fill" :class="r.statusCls" :style="{ width: r.progress + '%' }" /></div>
                      <span class="prog__pct mono">{{ r.progress }}%</span>
                    </td>
                  </tr>
                  <tr v-if="rows.length === 0"><td colspan="4" class="bs-empty">当前范围内暂无运单，去「寄件下单」创建第一票</td></tr>
                </tbody>
              </table>
            </div>
          </div>
        </section>

      </div>
    </div>

    <!-- ============ 下钻详情抽屉（与大屏同一套玻璃/描边/配色） ============ -->
    <!-- 挂到 body：避免被祖先的 backdrop-filter 影响定位/裁剪，保证全屏遮罩与固定宽度 -->
    <Teleport to="body">
    <div v-if="drawer.open" class="drw-mask" @click.self="drawer.open = false">
      <aside class="drw-panel">
      <div class="drw">
        <header class="drw-head">
          <div class="drw-head-l">
            <button v-if="drawer.kind !== 'list'" class="drw-back" type="button" @click="drawer.kind = 'list'">‹ 返回</button>
            <div>
              <div class="drw-title">{{ drawer.title }}</div>
              <div class="drw-sub">{{ drawer.subtitle }}</div>
            </div>
          </div>
          <button class="drw-close" type="button" @click="drawer.open = false">×</button>
        </header>

        <!-- 列表模式 -->
        <div v-if="drawer.kind === 'list'" class="drw-body">
          <div v-if="drawer.loading" class="drw-empty">加载中…</div>
          <div v-else-if="!drawer.items.length" class="drw-empty">暂无相关数据</div>
          <ul v-else class="drw-list">
            <li v-for="(o, i) in drawer.items" :key="o.key" class="drw-item"
                :style="{ animationDelay: (i * 30) + 'ms' }" @click="openDetail(o)">
              <div class="di-top">
                <span class="di-no mono">{{ o.no }}</span>
                <span class="st" :class="o.statusCls">{{ o.statusText }}</span>
              </div>
              <div class="di-meta">
                <span>{{ o.isNotif ? o.receiver : ('收件人 ' + o.receiver) }}</span>
                <span v-if="!o.isNotif" class="di-prog"><em class="di-track"><i :class="o.statusCls" :style="{ width: o.progress + '%' }" /></em><b>{{ o.progress }}%</b></span>
              </div>
              <div class="di-arrow">›</div>
            </li>
          </ul>
        </div>

        <!-- 通知详情 -->
        <div v-else-if="drawer.kind === 'notif' && drawer.notif" class="drw-body">
          <div class="drw-card">
            <div class="dc-k">标题</div><div class="dc-v">{{ drawer.notif.title || '通知' }}</div>
            <div class="dc-k">时间</div><div class="dc-v mono">{{ drawer.notif.createdAt ? String(drawer.notif.createdAt).replace('T', ' ').slice(0, 16) : '—' }}</div>
            <div class="dc-k">运单号</div><div class="dc-v mono">{{ drawer.notif.expressNo || '—' }}</div>
            <div class="dc-k">状态</div><div class="dc-v"><span class="st" :class="drawer.notif.readAt ? 'st--mute' : 'st--run'">{{ drawer.notif.readAt ? '已读' : '未读' }}</span></div>
          </div>
          <div class="drw-sec-title">通知内容</div>
          <div class="drw-note">{{ drawer.notif.content || drawer.notif.detail || '—' }}</div>
        </div>

        <!-- 详情模式 -->
        <div v-else class="drw-body">
          <div class="drw-cards">
            <div class="drw-card">
              <div class="dc-k">运单号</div><div class="dc-v mono">{{ drawer.detail.no }}</div>
              <div class="dc-k">收件人</div><div class="dc-v">{{ drawer.detail.receiver }}</div>
              <div class="dc-k">当前状态</div>
              <div class="dc-v"><span class="st" :class="drawer.detail.statusCls">{{ drawer.detail.statusText }}</span></div>
              <div class="dc-k">整体进度</div>
              <div class="dc-v mono">{{ drawer.detail.progress }}%</div>
            </div>
          </div>

          <div class="drw-sec-title">物流轨迹</div>
          <div v-if="drawer.trackLoading" class="drw-empty">轨迹加载中…</div>
          <div v-else-if="drawer.trackError" class="drw-empty">{{ drawer.trackError }}</div>
          <div v-else-if="!drawer.tracks.length" class="drw-empty">暂无轨迹数据</div>
          <ul v-else class="drw-track">
            <li v-for="(t, i) in drawer.tracks" :key="i" class="tk" :class="{ first: i === 0 }">
              <span class="tk-dot" />
              <span class="tk-line" v-if="i !== drawer.tracks.length - 1" />
              <div class="tk-body">
                <div class="tk-desc">{{ t.desc || t.description || t.context || t.status || '—' }}</div>
                <div class="tk-time mono">{{ t.time || t.acceptTime || '' }}</div>
              </div>
            </li>
          </ul>
        </div>
      </div>
      </aside>
    </div>
    </Teleport>
  </div>
</template>

<script setup>
import { ref, computed, reactive, watch, onMounted, onBeforeUnmount } from 'vue'
import { api } from '../api'

// ── 数据：全部来自本人真实接口（myOrders / waybillDetail / myStats / unreadCount）──
const orders = ref([])
const waybills = ref({})          // expressNo → waybill detail
const stats = ref(null)
const unread = ref(0)
const updatedAt = ref(null)
let timer = null

// ══════════ 时间范围：控制整屏所有内容 ══════════
const ranges = [
  { key: 'today', label: '今天' },
  { key: '7d', label: '7 天' },
  { key: '30d', label: '一个月' },
  { key: '1y', label: '一年' },
  { key: 'older', label: '一年以上' },
]
const range = ref('30d')
const rangeLabel = computed(() => ranges.find(r => r.key === range.value)?.label || '')

// 后端时间可能带纳秒精度（2026-10-11T14:22:48.946726151），new Date() 解析不了，先截到秒
function parseTime(t) {
  if (!t) return null
  if (t instanceof Date) return isNaN(t.getTime()) ? null : t
  if (typeof t === 'number') { const d = new Date(t); return isNaN(d.getTime()) ? null : d }
  const s = String(t).trim()
  const m = s.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})/)
  if (m) return new Date(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +m[6])
  const d = new Date(s)
  return isNaN(d.getTime()) ? null : d
}
function startOfDay(d) { const x = new Date(d); x.setHours(0, 0, 0, 0); return x }
function inRange(t) {
  const d = parseTime(t)
  if (!d) return false
  const now = new Date()
  if (range.value === 'older') return d.getTime() < now.getTime() - 365 * 864e5
  if (range.value === 'today') return startOfDay(d).getTime() === startOfDay(now).getTime()
  const days = range.value === '7d' ? 7 : range.value === '30d' ? 30 : 365
  return d.getTime() >= now.getTime() - days * 864e5
}
// 整屏唯一的订单数据源
const scopedOrders = computed(() => orders.value.filter(o => inRange(o.createdAt)))

const WB_SEQ = ['CREATED', 'COLLECTED', 'TRANSPORT', 'DISPATCH', 'SIGNED']
const WB_LABEL = { CREATED: '已创建', COLLECTED: '已揽收', TRANSPORT: '运输中', DISPATCH: '派送中', SIGNED: '已签收', EXCEPTION: '异常', CANCELLED: '已取消' }
const ORDER_PROGRESS = { CREATED: 8, PAID: 20, WAYBILL_PENDING: 25, WAYBILL_CREATED: 30, CANCELLED: 0 }

function progressOf(o) {
  const wb = o.expressNo && waybills.value[o.expressNo]
  if (wb && wb.status) {
    if (wb.status === 'EXCEPTION') return 100
    const i = WB_SEQ.indexOf(wb.status)
    if (i >= 0) return [30, 45, 65, 85, 100][i]
    if (wb.status === 'CANCELLED') return 0
  }
  return ORDER_PROGRESS[o.status] ?? 5
}
function statusOf(o) {
  const wb = o.expressNo && waybills.value[o.expressNo]
  if (wb && wb.status) return wb.status
  return o.status
}

// 运单状态兜底：优先取运单详情里的真实状态，没有则退回订单状态
function wbStatusOf(o) {
  const w = o.expressNo && waybills.value[o.expressNo]
  return (w && w.status) || o.status
}

// 统一的「订单 → 大屏行」映射；列表页与大屏表格共用，避免两套口径
function buildRows(list) {
  return [...list]
    .sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')))
    .map((o) => {
      const st = statusOf(o)
      return {
        key: o.orderNo || o.id,
        no: o.expressNo || o.orderNo,
        receiver: o.receiverName || '—',
        statusText: WB_LABEL[st] || ({ CREATED: '已创建', PAID: '已支付', WAYBILL_PENDING: '运单待生成', WAYBILL_CREATED: '已生成运单', CANCELLED: '已取消' }[st] || st || '—'),
        statusCls: st === 'EXCEPTION' ? 'st--danger' : st === 'SIGNED' ? 'st--ok' : st === 'CANCELLED' ? 'st--mute' : 'st--run',
        progress: progressOf(o),
        raw: o,
      }
    })
}

const rows = computed(() => buildRows(scopedOrders.value))

const totalOrders = computed(() => scopedOrders.value.length)
const movingCount = computed(() => scopedOrders.value.filter((o) => {
  return ['COLLECTED', 'TRANSPORT', 'DISPATCH', 'PAID', 'WAYBILL_CREATED'].includes(wbStatusOf(o))
}).length)
const signedCount = computed(() => Object.values(waybills.value).filter((w) => w.status === 'SIGNED').length)
const exceptionCount = computed(() => Object.values(waybills.value).filter((w) => w.status === 'EXCEPTION').length)
const unpaidCount = computed(() => orders.value.filter((o) => o.status === 'CREATED').length)
const loadPct = computed(() => (totalOrders.value ? Math.round((movingCount.value / totalOrders.value) * 100) : 0))

// 下单量分桶：按所选范围自动切换粒度（今天→小时 / 7天→日 / 一个月→日 / 一年→月 / 一年以上→年）
const trend = computed(() => {
  const now = new Date()
  const r = range.value
  let buckets = []
  if (r === 'today') {
    for (let h = 0; h < 24; h++) buckets.push({ label: String(h).padStart(2, '0'), count: 0 })
    scopedOrders.value.forEach(o => { const d = parseTime(o.createdAt); if (d) buckets[d.getHours()].count++ })
  } else if (r === '7d' || r === '30d') {
    const n = r === '7d' ? 7 : 30
    const idx = {}
    for (let i = n - 1; i >= 0; i--) {
      const d = new Date(now.getFullYear(), now.getMonth(), now.getDate() - i)
      idx[d.toDateString()] = buckets.length
      buckets.push({ label: `${d.getMonth() + 1}/${d.getDate()}`, count: 0 })
    }
    scopedOrders.value.forEach(o => { const d = parseTime(o.createdAt); if (!d) return; const k = d.toDateString(); if (k in idx) buckets[idx[k]].count++ })
  } else if (r === '1y') {
    const idx = {}
    for (let i = 11; i >= 0; i--) {
      const d = new Date(now.getFullYear(), now.getMonth() - i, 1)
      idx[`${d.getFullYear()}-${d.getMonth()}`] = buckets.length
      buckets.push({ label: `${String(d.getFullYear()).slice(2)}/${d.getMonth() + 1}`, count: 0 })
    }
    scopedOrders.value.forEach(o => { const d = parseTime(o.createdAt); if (!d) return; const k = `${d.getFullYear()}-${d.getMonth()}`; if (k in idx) buckets[idx[k]].count++ })
  } else {
    const byYear = {}
    scopedOrders.value.forEach(o => { const d = parseTime(o.createdAt); if (!d) return; const y = d.getFullYear(); byYear[y] = (byYear[y] || 0) + 1 })
    const ys = Object.keys(byYear).sort()
    buckets = ys.length ? ys.map(y => ({ label: y + '年', count: byYear[y] })) : [{ label: '—', count: 0 }]
  }
  return { counts: buckets.map(b => b.count), labels: buckets.map(b => b.label) }
})
const daily7 = computed(() => trend.value.counts)

function sparkPoints(series, w = 100, h = 28) {
  const max = Math.max(...series, 1)
  return series.map((v, i) => `${((i / Math.max(series.length - 1, 1)) * w).toFixed(1)},${(h - 3 - (v / max) * (h - 6)).toFixed(1)}`).join(' ')
}
const routeLine = computed(() => sparkPoints(daily7.value, 600, 90))
const routeDots = computed(() =>
  daily7.value.map((v, i) => {
    const max = Math.max(...daily7.value, 1)
    return [+((i / Math.max(daily7.value.length - 1, 1)) * 600).toFixed(1), +(90 - 4 - (v / max) * 78).toFixed(1)]
  })
)

const kpis = computed(() => [
  { key: 'all', icon: 'kpi-box', label: '我的订单', value: totalOrders.value, unit: '', trend: '7日', trendCls: 'up', spark: sparkPoints(daily7.value) },
  { key: 'moving', icon: 'kpi-truck', label: '在途运单', value: movingCount.value, unit: '', trend: '实时', trendCls: 'up', ratio: loadPct.value, color: 'linear-gradient(90deg,#38bdf8,#22d3ee)' },
  { key: 'signed', icon: 'kpi-check', label: '已签收', value: signedCount.value, unit: '', trend: '累计', trendCls: 'up', ratio: totalOrders.value ? Math.round((signedCount.value / totalOrders.value) * 100) : 0, color: 'linear-gradient(90deg,#34d399,#10b981)' },
  { key: 'exception', icon: 'kpi-alert', label: '异常件', value: exceptionCount.value, unit: '', trend: exceptionCount.value ? '关注' : '正常', trendCls: exceptionCount.value ? 'down' : 'up', ratio: totalOrders.value ? Math.round((exceptionCount.value / totalOrders.value) * 100) : 0, color: 'linear-gradient(90deg,#f87171,#ef4444)' },
  { key: 'unpaid', icon: 'kpi-wallet', label: '待支付', value: unpaidCount.value, unit: '', trend: '待办', trendCls: unpaidCount.value ? 'down' : 'up', ratio: totalOrders.value ? Math.round((unpaidCount.value / totalOrders.value) * 100) : 0, color: 'linear-gradient(90deg,#f59e0b,#fbbf24)' },
  { key: 'unread', icon: 'kpi-bell', label: '未读通知', value: unread.value, unit: '', trend: '实时', trendCls: 'up', ratio: Math.min(unread.value * 10, 100), color: 'linear-gradient(90deg,#a78bfa,#8b5cf6)' },
])

// 大屏高级化：KPI 数字 count-up 滚动 + sparkline 面积/末端光点工具
const display = reactive({})
function tween(label, target) {
  if (typeof target !== 'number') { display[label] = target; return }
  const from = typeof display[label] === 'number' ? display[label] : 0
  const t0 = performance.now(); const dur = 700
  function step(now) {
    // 钳制到 [0,1]：性能计时偶发回退（now < t0）时 p 会变负数，
    // 经 easeOutCubic 三次方放大后会让 KPI 数字瞬间变成 -10000 量级的乱值。
    const p = Math.min(Math.max((now - t0) / dur, 0), 1)
    const e = 1 - Math.pow(1 - p, 3) // easeOutCubic
    display[label] = Math.round(from + (target - from) * e)
    if (p < 1) requestAnimationFrame(step)
  }
  requestAnimationFrame(step)
}
function areaOf(pts) { if (!pts) return ''; return pts + ' 100,28 0,28' }
function lastXY(pts) {
  if (!pts) return { x: 0, y: 0 }
  const arr = pts.trim().split(' ').map(s => s.split(',').map(Number))
  return arr.length ? { x: arr[arr.length - 1][0], y: arr[arr.length - 1][1] } : { x: 0, y: 0 }
}
const lastX = (p) => lastXY(p).x
const lastY = (p) => lastXY(p).y
watch(kpis, (list) => list.forEach(k => tween(k.label, k.value)), { immediate: true, deep: true })

// ── 下钻详情：点卡片 / 点表格行 / 点光轨条 → 展开对应明细 ──
// 数据全部来自已有接口（myOrders / waybillDetail / track / myNotifications）与已加载状态，不新增后端。
const drawer = reactive({
  open: false, kind: 'list', title: '', subtitle: '',
  items: [], loading: false,
  detail: null, notif: null, tracks: [], trackLoading: false, trackError: '',
})

const KPI_FILTERS = {
  all: { title: '我的订单', sub: '全部下单记录', fn: () => true },
  moving: { title: '在途运单', sub: '已支付 / 已揽收 / 运输中 / 派送中', fn: (o) => ['COLLECTED', 'TRANSPORT', 'DISPATCH', 'PAID', 'WAYBILL_CREATED'].includes(wbStatusOf(o)) },
  signed: { title: '已签收运单', sub: '已完成签收', fn: (o) => wbStatusOf(o) === 'SIGNED' },
  exception: { title: '异常件', sub: '物流状态异常', fn: (o) => wbStatusOf(o) === 'EXCEPTION' },
  unpaid: { title: '待支付订单', sub: '已下单、尚未支付运费', fn: (o) => o.status === 'CREATED' },
  unread: { title: '未读通知', sub: '最近的未读消息', fn: () => false },
}

function openKpi(k) {
  const conf = KPI_FILTERS[k && k.key] || KPI_FILTERS.all
  drawer.title = conf.title
  drawer.subtitle = conf.sub
  drawer.kind = 'list'
  drawer.detail = null
  drawer.tracks = []
  drawer.trackError = ''
  drawer.open = true
  if (k && k.key === 'unread') { loadNotifications(); return }
  drawer.items = buildRows(scopedOrders.value.filter(conf.fn))
}

async function loadNotifications() {
  drawer.loading = true
  drawer.items = []
  try {
    const r = await api.myNotifications(30)
    const list = ((r && r.data) || []).filter((n) => inRange(n.createdAt))
    drawer.items = list.map((n) => ({
      key: n.id,
      no: n.expressNo || n.orderNo || (n.title || '通知'),
      receiver: n.title || '通知',
      statusText: n.readAt ? '已读' : '未读',
      statusCls: n.readAt ? 'st--mute' : 'st--run',
      progress: 100,
      raw: n,
      isNotif: true,
    }))
    drawer.subtitle = '共 ' + drawer.items.length + ' 条（点击可前往通知中心查看完整内容）'
  } catch (_) {
    drawer.subtitle = '通知加载失败，请稍后重试'
  } finally {
    drawer.loading = false
  }
}

function openRow(r) { openDetail(r) }
function openRoute() { openKpi({ key: 'all' }) }

function openDetail(r) {
  if (!r || !r.raw) return
  drawer.open = true          // 从表格行直接进入时也要打开抽屉
  if (r.isNotif) {            // 通知条目 → 通知详情
    drawer.kind = 'notif'
    drawer.notif = r.raw
    return
  }
  // 若当前没有列表上下文（例如直接点表格行进来），补一份完整列表，保证「返回」有内容
  if (!drawer.items.length) {
    drawer.items = buildRows(scopedOrders.value)
    drawer.title = '我的订单'
    drawer.subtitle = '全部下单记录'
  }
  drawer.kind = 'detail'
  drawer.detail = r
  drawer.tracks = []
  drawer.trackError = ''
  loadTrack(r.raw.expressNo)
}

async function loadTrack(expressNo) {
  if (!expressNo) { drawer.trackError = '该订单尚未生成运单号，暂无轨迹'; return }
  drawer.trackLoading = true
  try {
    const r = await api.track(expressNo)
    const d = r && typeof r === 'object' && r.data ? r.data : r
    const arr = Array.isArray(d) ? d : (d && d.traces) || []
    drawer.tracks = arr.slice().reverse()
  } catch (_) {
    drawer.trackError = '轨迹加载失败，请稍后重试'
  } finally {
    drawer.trackLoading = false
  }
}

const updatedText = computed(() => {
  if (!updatedAt.value) return '加载中…'
  const d = new Date(updatedAt.value)
  const p = (n) => String(n).padStart(2, '0')
  return `更新于 ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
})

async function load() {
  try {
    const [o, s, u] = await Promise.all([
      api.myOrders().catch(() => ({ data: [] })),
      api.myStats().catch(() => null),
      api.unreadCount().catch(() => ({ data: { unread: 0 } })),
    ])
    orders.value = (o && o.data) || []
    stats.value = s && s.data
    unread.value = (u && u.data && u.data.unread) || 0
    // 仅对最近 8 票有运单号的订单拉取真实运单状态（控制请求量）
    const targets = orders.value.filter((x) => x.expressNo).slice(0, 8)
    const details = await Promise.all(targets.map((x) => api.waybillDetail(x.expressNo).catch(() => null)))
    const map = {}
    details.forEach((d, i) => { if (d && d.data) map[targets[i].expressNo] = d.data })
    waybills.value = map
    updatedAt.value = Date.now()
  } catch (_) { /* 静默，下轮重试 */ }
}

// 运单表自动轮播（hover 暂停）
const tblScrollRef = ref(null)
const autoScrollOn = ref(true)
let scrollTimer = null
function tickScroll() {
  const el = tblScrollRef.value
  if (!el || !autoScrollOn.value) return
  if (el.scrollHeight <= el.clientHeight + 2) return
  el.scrollTop += 1
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 1) el.scrollTop = 0
}

onMounted(() => {
  load()
  timer = setInterval(load, 15000)
  scrollTimer = setInterval(tickScroll, 55)
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
  if (scrollTimer) clearInterval(scrollTimer)
})
</script>

<style scoped>
.bs-sprite { position: absolute; width: 0; height: 0; overflow: hidden; }
.bs { position: relative; min-height: 100%; padding: 20px 26px 26px; }
.bs-panel {
  position: relative; max-width: 1240px; margin: 0 auto;
  background: linear-gradient(160deg, rgba(18,27,49,0.76), rgba(7,11,24,0.78));
  border: 1px solid rgba(158, 195, 245, 0.22);
  border-radius: 20px; padding: 24px 28px 26px;

  backdrop-filter: blur(20px) saturate(125%); -webkit-backdrop-filter: blur(20px) saturate(125%);
  box-shadow: 0 40px 110px rgba(0,0,0,0.66), 0 0 0 1px rgba(255,255,255,0.03),
              0 0 70px rgba(56,189,248,0.06), inset 0 1px 0 rgba(255,255,255,0.13);
}
.bs-panel::before {
  content: ''; position: absolute; inset: 0; border-radius: 20px;
  background: radial-gradient(560px 260px at 100% 0%, rgba(245,158,11,0.11), transparent 60%),
              radial-gradient(500px 260px at 0% 100%, rgba(56,189,248,0.13), transparent 60%);
  pointer-events: none;
}
/* 四角细括号：参考图面板边缘的克制装饰 */
.bs-panel::after {
  content: ''; position: absolute; inset: 9px; border-radius: 14px; pointer-events: none; opacity: .55;
  background:
    linear-gradient(90deg, rgba(125,205,255,.6), transparent) 0 0 / 26px 1px no-repeat,
    linear-gradient(180deg, rgba(125,205,255,.6), transparent) 0 0 / 1px 26px no-repeat,
    linear-gradient(270deg, rgba(125,205,255,.6), transparent) 100% 0 / 26px 1px no-repeat,
    linear-gradient(180deg, rgba(125,205,255,.6), transparent) 100% 0 / 1px 26px no-repeat,
    linear-gradient(90deg, rgba(125,205,255,.6), transparent) 0 100% / 26px 1px no-repeat,
    linear-gradient(0deg, rgba(125,205,255,.6), transparent) 0 100% / 1px 26px no-repeat,
    linear-gradient(270deg, rgba(125,205,255,.6), transparent) 100% 100% / 26px 1px no-repeat,
    linear-gradient(0deg, rgba(125,205,255,.6), transparent) 100% 100% / 1px 26px no-repeat;
}
.bs-head { position: relative; display: flex; align-items: flex-end; justify-content: space-between; padding-bottom: 16px; border-bottom: 1px solid var(--line-neutral-strong); margin-bottom: 20px; }
.bs-head::after {
  content: ''; position: absolute; left: 0; bottom: -1px; width: 210px; height: 1px;
  background: linear-gradient(90deg, rgba(56,189,248,0.85), rgba(56,189,248,0));
}
.bs-title__main {
  font-family: var(--font-display);
  font-size: 31px; font-weight: 600; letter-spacing: 8px; text-indent: 2px;
  background: linear-gradient(180deg, #ffffff 0%, #dfeaff 50%, #a5bde0 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
  filter: drop-shadow(0 0 26px rgba(110,175,255,0.3));
}
.bs-title__sub { margin-top: 9px; font-size: 11.5px; letter-spacing: 5px; color: var(--text-3, #8b98b8); }
.bs-head-right { display: flex; align-items: center; gap: 8px; font-size: 12px; color: var(--text-3, #8b98b8); letter-spacing: 1px; }
.live-dot { width: 8px; height: 8px; border-radius: 50%; background: #34d399; box-shadow: 0 0 8px #34d399; animation: bsPulse 2s ease-in-out infinite; }
.live-text { font-weight: 700; letter-spacing: 2px; color: #34d399; }
.bs-updated { font-variant-numeric: tabular-nums; }
@keyframes bsPulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.35; } }

.bs-grid { display: grid; grid-template-columns: 5fr 6fr; grid-template-areas: "kpis table"; gap: 16px; }
.bs-kpis { grid-area: kpis; display: grid; grid-template-columns: repeat(3, 1fr); grid-template-rows: repeat(2, auto); align-content: start; gap: 12px; }
.kpi { position: relative; background: linear-gradient(160deg, rgba(26,38,64,0.70), rgba(12,18,34,0.66)); border: 1px solid var(--line-neutral); border-radius: 14px; padding: 14px 16px 12px; transition: transform .25s ease, box-shadow .25s ease, border-color .25s ease; overflow: hidden; box-shadow: 0 10px 28px rgba(0,0,0,0.32), inset 0 1px 0 rgba(255,255,255,0.06); }
.kpi::before { content: ''; position: absolute; top: 0; left: 0; right: 0; height: 2px; background: linear-gradient(90deg, transparent, rgba(56,189,248,0.65), transparent); opacity: 0; transition: opacity .3s ease; }
.kpi:hover { transform: translateY(-4px); border-color: rgba(120,200,255,0.45); box-shadow: 0 18px 44px rgba(0,0,0,0.46), 0 0 0 1px rgba(56,189,248,0.20), 0 12px 36px rgba(56,189,248,0.16); }
.kpi:hover::before { opacity: 1; }
.kpi__top { display: flex; justify-content: space-between; align-items: center; }
.kpi__icon {
  width: 30px; height: 30px; display: grid; place-items: center; flex: 0 0 auto;
  border-radius: 9px;
  background: rgba(120,190,255,0.09);
  border: 1px solid rgba(150,200,255,0.22);
  box-shadow: inset 0 1px 0 rgba(255,255,255,0.10), 0 0 14px rgba(56,189,248,0.10);
}
.kpi__icon svg {
  width: 17px; height: 17px; fill: none; stroke: #9dd4ff; stroke-width: 1.5;
  stroke-linecap: round; stroke-linejoin: round;
  filter: drop-shadow(0 0 5px rgba(56,189,248,0.55));
}
.kpi__trend { font-size: 10px; letter-spacing: 1px; padding: 2px 8px; border-radius: 999px; }
.kpi__trend.up { color: #34d399; background: rgba(52, 211, 153, 0.12); }
.kpi__trend.down { color: #f59e0b; background: rgba(245, 158, 11, 0.12); }
.kpi__num { margin-top: 6px; font-size: 34px; font-weight: 800; font-variant-numeric: tabular-nums; line-height: 1; text-shadow: 0 2px 20px rgba(56,189,248,0.22); }
.kpi__val { background: linear-gradient(90deg, #ffffff 0%, #cdebff 55%, #7dd3fc 100%); -webkit-background-clip: text; background-clip: text; color: transparent; }
.kpi__unit { font-size: 12px; color: var(--text-3, #8b98b8); margin-left: 4px; }
.kpi__label { font-size: 11px; letter-spacing: 2px; color: var(--text-3, #8b98b8); margin-top: 2px; }
.kpi__spark { width: 100%; height: 26px; margin-top: 8px; display: block; }
.kpi__bar { margin-top: 10px; height: 4px; border-radius: 999px; background: rgba(255, 255, 255, 0.07); overflow: hidden; }
.kpi__bar-fill { height: 100%; border-radius: 999px; transition: width .6s ease; }

.bs-table-card { grid-area: table; background: var(--surface-1); border: 1px solid var(--line-neutral); border-radius: 12px; padding: 14px 16px; min-width: 0; }
.bs-card-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 10px; }
.bs-card-title { font-size: 13px; font-weight: 700; letter-spacing: 2px; color: #dbe7ff; }
.bs-card-sub { font-size: 11px; color: var(--text-3, #8b98b8); }
.bs-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; font-size: 12.5px; }
.tbl-wrap { flex: 1; display: flex; flex-direction: column; min-height: 0; }
.tbl-head { flex: 0 0 auto; padding-right: 6px; }
.bs-table--head th { border-bottom: 1px solid var(--line-neutral-strong, rgba(165,190,230,0.24)); }
.c-no { width: 27%; } .c-mid { width: 21%; } .c-prog { width: 31%; }
.bs-table th { text-align: left; font-size: 10.5px; letter-spacing: 2px; color: var(--text-3, #8b98b8); font-weight: 600; padding: 6px 8px; border-bottom: 1px solid var(--line-neutral-strong); }
.bs-table td { padding: 9px 8px; border-bottom: 1px solid rgba(226,232,240,0.05); color: #c9d6f2; }
.mono { font-family: 'JetBrains Mono', 'SFMono-Regular', Consolas, monospace; font-size: 12px; }
.th-progress { width: 34%; }
.td-progress { display: flex; align-items: center; gap: 8px; }
.prog { position: relative; flex: 1; height: 4px; border-radius: 999px; background: rgba(255, 255, 255, 0.08); overflow: hidden; }
.prog__fill { position: relative; height: 100%; border-radius: 999px; overflow: hidden; transition: width .6s ease; background: linear-gradient(90deg, #38bdf8, #22d3ee); }
.prog__fill::after { content: ''; position: absolute; inset: 0; background: linear-gradient(90deg, transparent, rgba(255,255,255,0.5), transparent); transform: translateX(-100%); animation: progShine 2.4s ease-in-out infinite; }
@keyframes progShine { 0% { transform: translateX(-100%); } 60%, 100% { transform: translateX(100%); } }
.prog__fill.st--ok { background: linear-gradient(90deg, #34d399, #10b981); }
.prog__fill.st--danger { background: linear-gradient(90deg, #f87171, #ef4444); }
.prog__fill.st--mute { background: rgba(148, 163, 184, 0.5); }
.prog__pct { color: #9fb2d8; min-width: 34px; text-align: right; }
.st { font-size: 11px; padding: 2px 9px; border-radius: 999px; letter-spacing: 1px; }
.st--run { color: #7dd3fc; background: rgba(56, 189, 248, 0.12); }
.st--ok { color: #6ee7b7; background: rgba(52, 211, 153, 0.12); }
.st--danger { color: #fca5a5; background: rgba(248, 113, 113, 0.14); }
.st--mute { color: #94a3b8; background: rgba(148, 163, 184, 0.12); }
.bs-empty { text-align: center; color: var(--text-3, #8b98b8); padding: 22px 0 !important; }

.bs-route-card { grid-area: route; display: flex; align-items: center; gap: 18px; min-height: 168px;
  background: var(--surface-1); border: 1px solid var(--line-neutral); border-radius: 12px; padding: 16px 22px; }
.bs-route-ico {
  width: 46px; height: 46px; flex: 0 0 auto; display: grid; place-items: center; border-radius: 12px;
  background: rgba(120,190,255,0.07); border: 1px solid rgba(150,200,255,0.20);
  box-shadow: inset 0 1px 0 rgba(255,255,255,0.08);
}
.bs-route-ico svg {
  width: 26px; height: 26px; fill: none; stroke: #8fc9ff; stroke-width: 1.3;
  stroke-linecap: round; stroke-linejoin: round;
  filter: drop-shadow(0 0 7px rgba(56,189,248,0.55));
}
.bs-route-k { font-size: 11px; letter-spacing: 2px; color: var(--text-3, #8b98b8); }
.bs-route-v { font-size: 18px; font-weight: 800; color: #fff; }
.bs-route-line { flex: 1; height: 84px; min-width: 0; }
.route-dot { filter: drop-shadow(0 0 5px rgba(103, 232, 249, 0.9)); animation: dotPulse 2.4s ease-in-out infinite; }
@keyframes dotPulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.4; } }
.bs-route-right { text-align: right; }
.bs-route-cap { font-size: 10.5px; color: var(--text-3, #8b98b8); margin-top: 2px; }
.bs-table tbody tr { transition: background .2s ease; }
.bs-table tbody tr:hover td { background: rgba(56,189,248,0.06); }
.spark-end { filter: drop-shadow(0 0 4px rgba(125,211,252,0.9)); animation: dotPulse 2.4s ease-in-out infinite; }

@media (max-width: 960px) {
  .bs-grid { grid-template-columns: 1fr; grid-template-areas: "kpis" "table"; }
  .bs-kpis { grid-template-columns: repeat(2, 1fr); }
}
/* ================= 可点击：卡片 / 表格行 / 光轨条 ================= */
.kpi--clickable { cursor: pointer; }
.kpi--clickable:active { transform: translateY(-1px) scale(.985); }
.kpi__more {
  margin-top: 6px; font-size: 10.5px; letter-spacing: 1.5px; color: #7dd3fc;
  opacity: 0; transform: translateX(-4px);
  transition: opacity .24s ease, transform .24s ease;
}
.kpi--clickable:hover .kpi__more { opacity: 1; transform: translateX(0); }
.tr--clickable { cursor: pointer; }
.tr--clickable:hover td { background: rgba(56,189,248,0.10); }
.rc--clickable { cursor: pointer; transition: border-color .25s ease, box-shadow .25s ease, transform .25s ease; }
.rc--clickable:hover {
  border-color: rgba(120,200,255,0.42); transform: translateY(-2px);
  box-shadow: 0 0 0 1px rgba(56,189,248,0.16), 0 16px 40px rgba(0,0,0,0.42);
}

/* ================= 入场动效：面板浮现 + KPI 错峰 ================= */
@keyframes bsPanelIn { from { opacity: 0; transform: translateY(14px) scale(.995); } to { opacity: 1; transform: none; } }
@keyframes bsKpiIn { from { opacity: 0; transform: translateY(10px); } to { opacity: 1; transform: none; } }
@keyframes headScan { 0%, 100% { width: 210px; opacity: .9; } 50% { width: 340px; opacity: .5; } }
.bs-panel { animation: bsPanelIn .5s cubic-bezier(.22,.8,.3,1) both; }
.kpi { animation: bsKpiIn .42s cubic-bezier(.22,.8,.3,1) both; }
.bs-head::after { animation: headScan 6s ease-in-out infinite; }

/* ================= 下钻详情抽屉（与大屏同一套玻璃 + 描边 + 配色） ================= */
.drw-mask {
  position: fixed; inset: 0; z-index: 2200;
  display: flex; justify-content: flex-end;
  background: rgba(2, 6, 18, 0.62);
  backdrop-filter: blur(6px); -webkit-backdrop-filter: blur(6px);
  animation: drwMaskIn .24s ease both;
}
@keyframes drwMaskIn { from { opacity: 0; } to { opacity: 1; } }
.drw-panel {
  width: 600px; max-width: 94vw; height: 100%;
  display: flex; flex-direction: column;
  background: linear-gradient(180deg, rgba(13,21,42,0.97) 0%, rgba(7,11,24,0.98) 100%);
  border-left: 1px solid rgba(158,195,245,0.24);
  box-shadow: -34px 0 90px rgba(0,0,0,0.62), inset 1px 0 0 rgba(255,255,255,0.05);
  animation: drwPanelIn .32s cubic-bezier(.22,.8,.3,1) both;
}
@keyframes drwPanelIn { from { transform: translateX(28px); opacity: .4; } to { transform: none; opacity: 1; } }
.drw { display: flex; flex-direction: column; height: 100%; min-height: 0; color: #e8eefc; }
.drw-head {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 12px;
  padding: 18px 20px 14px; border-bottom: 1px solid rgba(150,190,240,0.18);
  background: linear-gradient(180deg, rgba(12,20,40,0.94), rgba(8,12,26,0.55));
}
.drw-head-l { display: flex; align-items: center; gap: 10px; min-width: 0; }
.drw-back {
  background: rgba(255,255,255,0.06); border: 1px solid rgba(150,190,240,0.26); color: #cfe0ff;
  border-radius: 8px; padding: 4px 10px; font-size: 12px; cursor: pointer; white-space: nowrap;
  transition: background .2s ease, border-color .2s ease, color .2s ease;
}
.drw-back:hover { background: rgba(56,189,248,0.16); border-color: rgba(120,200,255,0.5); color: #fff; }
.drw-title {
  font-family: var(--font-display, Georgia, serif);
  font-size: 19px; letter-spacing: 4px; color: #fff;
  text-shadow: 0 0 18px rgba(120,180,255,0.28);
}
.drw-sub { margin-top: 5px; font-size: 11.5px; letter-spacing: 1.5px; color: #8b98b8; }
.drw-close {
  flex: 0 0 auto; width: 30px; height: 30px; border-radius: 8px; cursor: pointer;
  background: rgba(255,255,255,0.05); border: 1px solid rgba(150,190,240,0.22);
  color: #cbd8f2; font-size: 18px; line-height: 1; display: grid; place-items: center;
  transition: background .2s ease, border-color .2s ease, color .2s ease;
}
.drw-close:hover { background: rgba(248,113,113,0.18); border-color: rgba(248,113,113,0.45); color: #fff; }
.drw-body { flex: 1; overflow: auto; padding: 14px 16px 24px; }
.drw-empty { padding: 44px 0; text-align: center; color: #8b98b8; font-size: 13px; letter-spacing: 1px; }

@keyframes drwItemIn { from { opacity: 0; transform: translateX(10px); } to { opacity: 1; transform: none; } }
.drw-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px; }
.drw-item {
  position: relative; padding: 12px 30px 12px 14px; border-radius: 12px; cursor: pointer;
  background: linear-gradient(160deg, rgba(24,36,64,0.72), rgba(10,16,32,0.66));
  border: 1px solid rgba(150,190,240,0.16);
  animation: drwItemIn .32s ease both;
  transition: border-color .22s ease, transform .22s ease, box-shadow .22s ease;
}
.drw-item:hover {
  border-color: rgba(120,200,255,0.45); transform: translateX(-3px);
  box-shadow: 0 10px 26px rgba(0,0,0,0.42), 0 0 0 1px rgba(56,189,248,0.14);
}
.di-top { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.di-no { font-size: 13px; color: #dbe7ff; letter-spacing: .5px; }
.di-meta { margin-top: 9px; display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 11.5px; color: #8b98b8; }
.di-prog { display: inline-flex; align-items: center; gap: 8px; }
.di-track { display: block; width: 90px; height: 4px; border-radius: 999px; background: rgba(255,255,255,0.09); overflow: hidden; }
.di-track i { display: block; height: 100%; border-radius: 999px; background: linear-gradient(90deg,#38bdf8,#22d3ee); transition: width .5s ease; }
.di-track i.st--ok { background: linear-gradient(90deg,#34d399,#10b981); }
.di-track i.st--danger { background: linear-gradient(90deg,#f87171,#ef4444); }
.di-track i.st--mute { background: rgba(148,163,184,0.5); }
.di-prog b { font-weight: 600; color: #9fb2d8; font-variant-numeric: tabular-nums; }
.di-arrow { position: absolute; right: 11px; bottom: 12px; color: rgba(125,205,255,0.5); font-size: 15px; }

.drw-card {
  display: grid; grid-template-columns: 76px 1fr 76px 1fr; gap: 10px 12px; align-items: center;
  padding: 15px 16px; border-radius: 12px;
  background: linear-gradient(160deg, rgba(24,36,64,0.72), rgba(10,16,32,0.66));
  border: 1px solid rgba(150,190,240,0.16);
}
.dc-k { font-size: 11px; letter-spacing: 1.5px; color: #8b98b8; }
.dc-v { font-size: 13px; color: #dbe7ff; }
.drw-sec-title { position: relative; margin: 20px 0 14px; padding-left: 11px; font-size: 12.5px; letter-spacing: 3px; color: #cfe0ff; }
.drw-sec-title::before {
  content: ''; position: absolute; left: 0; top: 50%; transform: translateY(-50%);
  width: 3px; height: 13px; border-radius: 2px;
  background: linear-gradient(180deg,#38bdf8,#6366f1); box-shadow: 0 0 10px rgba(56,189,248,0.7);
}
.drw-track { list-style: none; margin: 0; padding: 0; }
.tk { position: relative; display: flex; gap: 14px; padding: 0 0 18px 4px; }
.tk-dot {
  position: relative; z-index: 1; flex: 0 0 auto; width: 9px; height: 9px; margin-top: 5px;
  border-radius: 50%; background: rgba(125,205,255,0.5); box-shadow: 0 0 0 3px rgba(56,189,248,0.10);
}
.tk.first .tk-dot { background: #7dd3fc; box-shadow: 0 0 12px rgba(56,189,248,0.95), 0 0 0 3px rgba(56,189,248,0.16); }
.tk-line {
  position: absolute; left: 8px; top: 16px; bottom: 2px; width: 1px;
  background: linear-gradient(180deg, rgba(56,189,248,0.5), rgba(56,189,248,0.06));
}
.tk-body { min-width: 0; }
.tk-desc { font-size: 12.5px; color: #dbe7ff; line-height: 1.6; }
.tk-time { margin-top: 4px; font-size: 11px; color: #7d8cab; }

/* ================= 时间范围分段控件 ================= */
.bs-range {
  display: inline-flex; padding: 3px; border-radius: 10px; gap: 2px;
  background: rgba(10,16,32,0.62); border: 1px solid rgba(150,190,240,0.22);
}
.rg {
  background: none; border: 0; color: var(--text-2, #9fb0d0); cursor: pointer;
  font-family: inherit; font-size: 12px; letter-spacing: 1px;
  padding: 5px 11px; border-radius: 7px; white-space: nowrap;
  transition: background .2s, color .2s, box-shadow .2s;
}
.rg:hover { color: #fff; background: rgba(120,190,255,0.10); }
.rg.on {
  color: #fff; font-weight: 600;
  background: linear-gradient(120deg, rgba(56,189,248,0.28), rgba(99,102,241,0.28));
  box-shadow: inset 0 0 0 1px rgba(125,200,255,0.45), 0 4px 14px rgba(56,189,248,0.24);
}

/* ================= 运单表：固定高度 + 上下滚动 / 自动轮播 ================= */
.bs-table-card { display: flex; flex-direction: column; }
.tbl-scroll {
  flex: 1; max-height: 340px; min-height: 280px; overflow-y: auto; scrollbar-gutter: stable;
  scrollbar-width: thin; scrollbar-color: rgba(120,190,255,0.35) transparent;
}
.tbl-scroll::-webkit-scrollbar { width: 6px; }
.tbl-scroll::-webkit-scrollbar-thumb { background: rgba(120,190,255,0.3); border-radius: 3px; }
.bs-table thead th { background: #0c1326; }

/* 通知详情正文 */
.drw-note {
  padding: 12px 14px; border-radius: 10px; font-size: 12.5px; line-height: 1.8; color: #b9cbe8;
  background: rgba(56,189,248,0.06); border: 1px solid rgba(56,189,248,0.18);
}
/* 滚动容器顶部渐隐：遮住“被裁切的首行”，避免看起来像表头被穿透 */
.tbl-scroll { mask-image: linear-gradient(180deg, transparent 0, #000 14px); -webkit-mask-image: linear-gradient(180deg, transparent 0, #000 14px); }
</style>

