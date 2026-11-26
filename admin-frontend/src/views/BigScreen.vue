<template>
  <div class="bs">
    <!-- 线性描边图标精灵 -->
    <svg class="bs-sprite" aria-hidden="true" focusable="false">
      <symbol id="kpi-box" viewBox="0 0 24 24"><path d="M12 3.6l7 3.9v9L12 20.4l-7-3.9v-9z"/><path d="M5 7.5l7 3.9 7-3.9"/><path d="M12 11.4v9"/></symbol>
      <symbol id="kpi-truck" viewBox="0 0 24 24"><path d="M2.8 7.2h10.4v9.2H2.8z"/><path d="M13.2 10.2h3.9l3.1 3.1v3.1h-7z"/><circle cx="7" cy="18.2" r="1.5"/><circle cx="16.8" cy="18.2" r="1.5"/></symbol>
      <symbol id="kpi-check" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.6"/><path d="M8.2 12.2l2.6 2.6 5-5.2"/></symbol>
      <symbol id="kpi-alert" viewBox="0 0 24 24"><path d="M12 4.2l8.6 15.6H3.4z"/><path d="M12 10v4.2"/><circle cx="12" cy="17.2" r=".9"/></symbol>
      <symbol id="kpi-wallet" viewBox="0 0 24 24"><rect x="3.2" y="6.8" width="17.6" height="11.6" rx="2.4"/><path d="M3.2 11.2h17.6"/><circle cx="16.4" cy="14.8" r="1.1"/></symbol>
      <symbol id="kpi-bell" viewBox="0 0 24 24"><path d="M17.6 16.4H6.4l1.7-2.6V9.6a4.3 4.3 0 018.6 0v4.2z"/><path d="M10.2 19.2a2 2 0 003.6 0"/></symbol>
      <symbol id="kpi-trend" viewBox="0 0 24 24"><path d="M3.4 16.6l5.6-5.6 3.6 3.6 7.4-7.4"/><path d="M15.4 7.2h5.2v5.2"/></symbol>
      <symbol id="kpi-bridge" viewBox="0 0 24 24"><path d="M2.6 18.4V13a9.4 9.4 0 0118.8 0v5.4"/><path d="M2.6 13h18.8"/><path d="M8 18.4V13"/><path d="M16 18.4V13"/><path d="M12 3.6v9.4"/></symbol>
    </svg>

    <div class="bs-panel">
      <!-- 面板头 -->
      <header class="bs-head">
        <div class="bs-title">
          <div class="bs-title__main">实时货运监控台</div>
          <div class="bs-title__sub">夜间模式 · 全网货运实时数据流（管理端）</div>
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
          <button class="bs-mini" type="button" :disabled="simulating" @click="simulate">
            {{ simulating ? '注入中…' : '⚡ 模拟异常' }}
          </button>
        </div>
      </header>

      <div class="bs-grid">
        <!-- KPI -->
        <section class="bs-kpis">
          <div v-for="(k, ki) in kpis" :key="k.label" class="kpi kpi--clickable"
               :style="{ animationDelay: (ki * 50) + 'ms' }"
               @click="openKpi(k)">
            <div class="kpi__top">
              <span class="kpi__icon"><svg viewBox="0 0 24 24" aria-hidden="true"><use :href="'#' + k.icon" /></svg></span>
              <span class="kpi__trend" :class="k.trendCls">{{ k.trend }}</span>
            </div>
            <div class="kpi__num"><span class="kpi__val">{{ display[k.label] ?? k.value }}</span><span v-if="k.unit" class="kpi__unit">{{ k.unit }}</span></div>
            <div class="kpi__label">{{ k.label }}</div>
            <div class="kpi__more">查看明细 ›</div>
          </div>
        </section>

        <!-- 运单表（可上下滚动 / 自动轮播） -->
        <section class="bs-table-card">
          <div class="bs-card-head">
            <span class="bs-card-title">全网运单 · 实时进度（{{ rangeLabel }}）</span>
            <span class="bs-card-sub">{{ wbRows.length }} 票</span>
          </div>
          <div class="tbl-wrap">
            <!-- 表头独立于滚动区：与表体共用 colgroup，列宽永远对齐，且不会被滚动行穿透 -->
            <div class="tbl-head">
              <table class="bs-table bs-table--head">
                <colgroup><col class="c-no" /><col class="c-mid" /><col class="c-mid" /><col class="c-prog" /></colgroup>
                <thead><tr><th>运单号</th><th>公司</th><th>状态</th><th>进度</th></tr></thead>
              </table>
            </div>
            <div ref="wbScrollRef" class="tbl-scroll" @mouseenter="pauseAuto('wb')" @mouseleave="resumeAuto('wb')">
              <table class="bs-table">
                <colgroup><col class="c-no" /><col class="c-mid" /><col class="c-mid" /><col class="c-prog" /></colgroup>
                <tbody>
                  <tr v-for="w in wbRows" :key="w.expressNo" class="tr--clickable" @click="openWaybill(w)">
                    <td class="mono">{{ w.expressNo }}</td>
                    <td>{{ w.company || '—' }}</td>
                    <td><span class="st" :class="w.statusCls">{{ w.statusText }}</span></td>
                    <td class="td-progress">
                      <div class="prog"><div class="prog__fill" :class="w.statusCls" :style="{ width: w.progress + '%' }" /></div>
                      <span class="prog__pct mono">{{ w.progress }}%</span>
                    </td>
                  </tr>
                  <tr v-if="wbRows.length === 0"><td colspan="4" class="bs-empty">当前时间范围内暂无运单</td></tr>
                </tbody>
              </table>
            </div>
          </div>
        </section>

        <!-- 异常等级 + 趋势 + 分布 -->
        <section class="bs-mid">
          <div class="lvl-row">
            <div v-for="lv in levels" :key="lv.key" class="lvl" :class="'lvl--' + lv.key"
                 @click="openEvents(lv.title, eventsOfLevel(lv.key), lv.sub)">
              <div class="lvl__k">{{ lv.label }} · 点击查看 ›</div>
              <div class="lvl__n mono">{{ lv.count }}</div>
              <div class="lvl__bar"><span :style="{ width: lv.pct + '%' }" /></div>
            </div>
          </div>

          <div class="bs-charts">
            <div class="chart chart--line">
              <div class="chart__title">
                <span class="dot dot--blue" />异常趋势（{{ rangeLabel }} · 点击查看）
                <span class="chart__meta">今日实时下单 <b>{{ traffic.totalCreated ?? 0 }}</b> 单 · TPS {{ traffic.tps ?? 0 }}</span>
              </div>
              <div v-if="!trend.hasData" class="chart__zero">
                <div class="chart__zero-t">当前时间范围内没有异常事件</div>
                <div class="chart__zero-s">可点右上角「⚡ 模拟异常」生成演示数据</div>
              </div>
              <svg v-else :viewBox="`0 0 ${LW} ${LH}`" class="chart__svg" preserveAspectRatio="none">
                <defs>
                  <linearGradient id="aLineFill" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stop-color="#38bdf8" stop-opacity="0.42" />
                    <stop offset="100%" stop-color="#38bdf8" stop-opacity="0" />
                  </linearGradient>
                  <linearGradient id="aLineStroke" x1="0" y1="0" x2="1" y2="0">
                    <stop offset="0%" stop-color="#38bdf8" /><stop offset="100%" stop-color="#a78bfa" />
                  </linearGradient>
                </defs>
                <g>
                  <line v-for="y in gridY" :key="'g' + y" :x1="0" :y1="y" :x2="LW" :y2="y" stroke="rgba(56,189,248,0.08)" />
                </g>
                <path :d="trend.area" fill="url(#aLineFill)" />
                <path :d="trend.line" fill="none" stroke="url(#aLineStroke)" stroke-width="2" stroke-linecap="round" />
                <circle v-for="(p, i) in trend.pts" :key="'d' + i" :cx="p.x" :cy="p.y" r="3"
                        fill="#a78bfa" stroke="#0b1220" stroke-width="1.5" class="pt" @click="openEvents('异常事件 · ' + p.label, p.items, '该时间点的异常明细')" />
                <line :x1="0" :y1="LH - 18" :x2="LW" :y2="LH - 18" stroke="rgba(148,163,184,0.18)" />
                <g class="axis-x">
                  <text v-for="(p, i) in trend.xLabels" :key="'x' + i" :x="p.x" :y="LH - 4" text-anchor="middle">{{ p.label }}</text>
                </g>
              </svg>
            </div>

            <div class="chart chart--bar">
              <div class="chart__title"><span class="dot dot--violet" />异常类型分布（点击查看）</div>
              <div v-if="typeBars.length === 0" class="chart__zero">
                <div class="chart__zero-t">暂无异常事件</div>
              </div>
              <div v-else class="bars">
                <div v-for="(b, i) in typeBars" :key="b.label" class="bar bar--clickable"
                     :style="{ '--delay': i * 70 + 'ms' }"
                     @click="openEvents('异常事件 · ' + b.label, b.items, b.count + ' 起')">
                  <div class="bar__count mono">{{ b.count }}</div>
                  <div class="bar__rail"><div class="bar__fill" :class="'bar__fill--' + b.level" :style="{ height: b.pct + '%' }" /></div>
                  <div class="bar__label">{{ b.label }} ›</div>
                </div>
              </div>
            </div>
          </div>
        </section>

      </div>

      <!-- 异常事件流水（可滚动） -->
      <div class="bs-feed">
        <div class="bs-card-head">
          <span class="bs-card-title">异常事件流水（{{ rangeLabel }} · 点击查看详情）</span>
          <span class="bs-card-sub">共 {{ evRows.length }} 条</span>
        </div>
        <div ref="feedScrollRef" class="feed-scroll" @mouseenter="pauseAuto('feed')" @mouseleave="resumeAuto('feed')">
          <div v-if="evRows.length === 0" class="bs-empty">该时间范围内没有异常事件，可点上方「⚡ 模拟异常」生成演示数据</div>
          <div v-for="e in evRows" :key="e.id" class="feed-item" @click="openEventDetail(e)">
            <span class="fi-dot" :class="'fi--' + e.level" />
            <div class="fi-body">
              <div class="fi-top">
                <span class="fi-level mono" :class="'fi--' + e.level">{{ levelLabel(e.level) }}</span>
                <span class="fi-type">{{ e.typeLabel || '异常' }}</span>
                <span class="fi-no mono">{{ e.expressNo || e.orderNo || '—' }}</span>
                <span class="fi-time mono">{{ fmtTime(e.time) }}</span>
              </div>
              <div class="fi-txt">{{ e.detail || '—' }}</div>
            </div>
            <span class="fi-arrow">›</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 下钻抽屉 -->
    <Teleport to="body">
      <div v-if="drawer.open" class="drw-mask" @click.self="drawer.open = false">
        <aside class="drw-panel">
          <div class="drw">
            <header class="drw-head">
              <div class="drw-head-l">
                <button v-if="drawer.kind === 'detail'" class="drw-back" type="button" @click="drawer.kind = 'list'">‹ 返回</button>
                <div>
                  <div class="drw-title">{{ drawer.title }}</div>
                  <div class="drw-sub">{{ drawer.subtitle }}</div>
                </div>
              </div>
              <button class="drw-close" type="button" @click="drawer.open = false">×</button>
            </header>

            <div v-if="drawer.kind !== 'detail'" class="drw-body">
              <div v-if="!drawer.items.length" class="drw-empty">暂无相关数据</div>
              <ul v-else class="drw-list">
                <li v-for="(it, i) in drawer.items" :key="it.key" class="drw-item"
                    :style="{ animationDelay: (i * 26) + 'ms' }" @click="onItemClick(it)">
                  <div class="di-top">
                    <span class="di-no mono">{{ it.no }}</span>
                    <span class="st" :class="it.cls">{{ it.tag }}</span>
                  </div>
                  <div class="di-meta"><span>{{ it.meta }}</span><span class="mono">{{ it.time }}</span></div>
                  <div class="di-arrow">›</div>
                </li>
              </ul>
            </div>

            <div v-else class="drw-body">
              <div class="drw-card">
                <div class="dc-k">运单号</div><div class="dc-v mono">{{ drawer.detail.no }}</div>
                <div class="dc-k">状态</div><div class="dc-v"><span class="st" :class="drawer.detail.cls">{{ drawer.detail.tag }}</span></div>
                <div class="dc-k">公司</div><div class="dc-v">{{ drawer.detail.company || '—' }}</div>
                <div class="dc-k">收件人</div><div class="dc-v">{{ drawer.detail.receiver || '—' }}</div>
                <div class="dc-k">创建时间</div><div class="dc-v mono">{{ drawer.detail.time || '—' }}</div>
              </div>
              <div v-if="drawer.detail.note" class="drw-note">{{ drawer.detail.note }}</div>
            </div>
          </div>
        </aside>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { ref, computed, reactive, watch, onMounted, onBeforeUnmount } from 'vue'
import { adminApi } from '../api'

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

// 后端时间带纳秒精度（2026-10-11T14:22:48.946726151），new Date() 会解析失败，
// 这里统一截到秒再解析，避免整屏数据被判成"不在范围内"。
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
  const r = range.value
  if (r === 'older') return d.getTime() < now.getTime() - 365 * 864e5
  if (r === 'today') return startOfDay(d).getTime() === startOfDay(now).getTime()
  const days = r === '7d' ? 7 : r === '30d' ? 30 : 365
  return d.getTime() >= now.getTime() - days * 864e5
}

// ══════════ 原始数据（全部走已有接口，无新增后端） ══════════
const allEvents = ref([])     // /report/admin/exception/recent-page
const allWaybills = ref([])   // /logistics/waybills
const traffic = ref({})
const updatedAt = ref(null)
const simulating = ref(false)
let timer = null

const WB_SEQ = ['CREATED', 'COLLECTED', 'TRANSPORT', 'DISPATCH', 'SIGNED']
const WB_LABEL = { CREATED: '已创建', COLLECTED: '已揽收', TRANSPORT: '运输中', DISPATCH: '派送中', SIGNED: '已签收', EXCEPTION: '异常', CANCELLED: '已取消' }
const LV_LABEL = { critical: '严重', warning: '警告', info: '一般' }

function levelLabel(l) { return LV_LABEL[l] || '一般' }
function fmtTime(t) {
  const d = parseTime(t)
  if (!d) return '—'
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getMonth() + 1}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

// 按范围过滤后的集合：整屏的每个数字都从这两个集合派生
const evRows = computed(() => allEvents.value.filter(e => inRange(e.time)))
const wbRaw = computed(() => allWaybills.value.filter(w => inRange(w.createdAt)))

// ══════════ KPI ══════════
const wbRows = computed(() => wbRaw.value.map((w) => {
  const i = WB_SEQ.indexOf(w.status)
  return {
    ...w,
    statusText: WB_LABEL[w.status] || w.status || '—',
    statusCls: w.status === 'EXCEPTION' ? 'st--danger' : w.status === 'SIGNED' ? 'st--ok' : w.status === 'CANCELLED' ? 'st--mute' : 'st--run',
    progress: w.status === 'EXCEPTION' ? 100 : i >= 0 ? [10, 30, 60, 85, 100][i] : 5,
  }
}))

const signedCount = computed(() => wbRaw.value.filter(w => w.status === 'SIGNED').length)
const criticalCount = computed(() => evRows.value.filter(e => e.level === 'critical').length)
const exceptionRate = computed(() => wbRaw.value.length ? +(evRows.value.length / wbRaw.value.length * 100).toFixed(1) : 0)

const kpis = computed(() => [
  { key: 'waybills', icon: 'kpi-truck', label: '运单总量', value: wbRaw.value.length, trend: rangeLabel.value, trendCls: 'up' },
  { key: 'exceptions', icon: 'kpi-alert', label: '异常事件', value: evRows.value.length, trend: evRows.value.length ? '关注' : '正常', trendCls: evRows.value.length ? 'down' : 'up' },
  { key: 'signed', icon: 'kpi-check', label: '已签收', value: signedCount.value, trend: rangeLabel.value, trendCls: 'up' },
  { key: 'critical', icon: 'kpi-alert', label: '严重异常', value: criticalCount.value, trend: criticalCount.value ? '关注' : '正常', trendCls: criticalCount.value ? 'down' : 'up' },
  { key: 'rate', icon: 'kpi-trend', label: '异常率', value: exceptionRate.value, unit: '%', trend: '占比', trendCls: exceptionRate.value > 5 ? 'down' : 'up' },
  { key: 'today', icon: 'kpi-bell', label: '今日实时下单', value: traffic.value.totalCreated ?? 0, trend: '实时', trendCls: 'up' },
])

// 数字滚动
const display = reactive({})
function tween(label, target) {
  if (typeof target !== 'number') { display[label] = target; return }
  const from = typeof display[label] === 'number' ? display[label] : 0
  const t0 = performance.now(); const dur = 650
  function step(now) {
    const p = Math.min(Math.max((now - t0) / dur, 0), 1)
    const e = 1 - Math.pow(1 - p, 3)
    display[label] = Math.round(from + (target - from) * e)
    if (p < 1) requestAnimationFrame(step)
  }
  requestAnimationFrame(step)
}
watch(kpis, (list) => list.forEach(k => tween(k.label, k.value)), { immediate: true, deep: true })

// ══════════ 异常等级四档 ══════════
const levels = computed(() => {
  const c = { critical: 0, warning: 0, info: 0 }
  evRows.value.forEach(e => { c[e.level] = (c[e.level] || 0) + 1 })
  const max = Math.max(c.critical, c.warning, c.info, 1)
  return [
    { key: 'critical', label: '严重', count: c.critical || 0, pct: (c.critical || 0) / max * 100, title: '严重等级事件', sub: '严重 · ' + rangeLabel.value },
    { key: 'warning', label: '警告', count: c.warning || 0, pct: (c.warning || 0) / max * 100, title: '警告等级事件', sub: '警告 · ' + rangeLabel.value },
    { key: 'info', label: '一般', count: c.info || 0, pct: (c.info || 0) / max * 100, title: '一般等级事件', sub: '一般 · ' + rangeLabel.value },
    { key: 'all', label: '总计', count: evRows.value.length, pct: 100, title: '全部异常事件', sub: rangeLabel.value + ' · 共 ' + evRows.value.length + ' 条' },
  ]
})

// ══════════ 趋势（按范围自动换桶） ══════════
const LW = 720, LH = 200
const trend = computed(() => {
  const now = new Date()
  const r = range.value
  let buckets = []
  if (r === 'today') {
    for (let h = 0; h < 24; h++) buckets.push({ label: String(h).padStart(2, '0'), idx: h, count: 0, items: [] })
    evRows.value.forEach(e => { const d = parseTime(e.time); if (d) { const b = buckets[d.getHours()]; b.count++; b.items.push(e) } })
  } else if (r === '7d' || r === '30d') {
    const n = r === '7d' ? 7 : 30
    const idx = {}
    for (let i = n - 1; i >= 0; i--) {
      const d = new Date(now.getFullYear(), now.getMonth(), now.getDate() - i)
      idx[d.toDateString()] = buckets.length
      buckets.push({ label: `${d.getMonth() + 1}/${d.getDate()}`, count: 0, items: [] })
    }
    evRows.value.forEach(e => { const d = parseTime(e.time); if (!d) return; const k = d.toDateString(); if (k in idx) { const b = buckets[idx[k]]; b.count++; b.items.push(e) } })
  } else if (r === '1y') {
    const idx = {}
    for (let i = 11; i >= 0; i--) {
      const d = new Date(now.getFullYear(), now.getMonth() - i, 1)
      idx[`${d.getFullYear()}-${d.getMonth()}`] = buckets.length
      buckets.push({ label: `${String(d.getFullYear()).slice(2)}/${d.getMonth() + 1}`, count: 0, items: [] })
    }
    evRows.value.forEach(e => { const d = parseTime(e.time); if (!d) return; const k = `${d.getFullYear()}-${d.getMonth()}`; if (k in idx) { const b = buckets[idx[k]]; b.count++; b.items.push(e) } })
  } else {
    const byYear = {}
    evRows.value.forEach(e => { const d = parseTime(e.time); if (!d) return; const y = d.getFullYear(); (byYear[y] = byYear[y] || []).push(e) })
    const ys = Object.keys(byYear).sort()
    buckets = ys.length
      ? ys.map(y => ({ label: y + '年', count: byYear[y].length, items: byYear[y] }))
      : [{ label: '—', count: 0, items: [] }]
  }

  const max = Math.max(...buckets.map(b => b.count), 1)
  const n = buckets.length
  const baseY = LH - 18
  const pts = buckets.map((b, i) => ({
    x: n > 1 ? (i / (n - 1)) * LW : LW / 2,
    y: baseY - (b.count / max) * (LH - 44),
    label: b.label, value: b.count, items: b.items,
  }))
  const line = pts.length ? 'M ' + pts.map(p => `${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' L ') : ''
  const area = pts.length
    ? `M ${pts[0].x} ${baseY} ` + pts.map(p => `L ${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' ') + ` L ${pts[pts.length - 1].x} ${baseY} Z`
    : ''
  const idxs = n <= 3 ? pts.map((_, i) => i) : [0, Math.floor((n - 1) / 2), n - 1]
  const xLabels = idxs.filter(i => i >= 0 && i < n).map(i => ({ x: pts[i].x, label: pts[i].label }))

  // 底部光轨用同一份桶
  const routePts = buckets.map((b, i) => ({
    x: +((n > 1 ? i / (n - 1) : 0.5) * 600).toFixed(1),
    y: +(90 - 6 - (b.count / max) * 74).toFixed(1),
  }))
  return {
    hasData: evRows.value.length > 0,
    pts, line, area, xLabels,
    routeLine: routePts.map(p => `${p.x},${p.y}`).join(' '),
    routeDots: routePts,
  }
})
const gridY = computed(() => [LH - 18 - LH * 0.25, LH - 18 - LH * 0.5, LH - 18 - LH * 0.75])

// ══════════ 类型分布 ══════════
const typeBars = computed(() => {
  const map = {}
  evRows.value.forEach(e => {
    const k = e.typeLabel || '其他'
    if (!map[k]) map[k] = { label: k, count: 0, items: [], level: e.level || 'info' }
    map[k].count++
    map[k].items.push(e)
  })
  const arr = Object.values(map).sort((a, b) => b.count - a.count).slice(0, 6)
  const max = Math.max(...arr.map(a => a.count), 1)
  arr.forEach(a => { a.pct = Math.max(8, Math.round(a.count / max * 100)) })
  return arr
})

// ══════════ 抽屉 ══════════
const drawer = reactive({
  open: false, kind: 'list', title: '', subtitle: '',
  items: [], detail: null,
})

function evToItem(e, i) {
  return {
    key: (e.id || '') + '-' + i,
    no: e.expressNo || e.orderNo || '—',
    tag: levelLabel(e.level),
    cls: e.level === 'critical' ? 'st--danger' : e.level === 'warning' ? 'st--warn' : 'st--run',
    meta: (e.typeLabel || '异常') + ' · ' + (e.detail || '—'),
    time: fmtTime(e.time),
    raw: e,
  }
}
function wbToItem(w) {
  return {
    key: w.expressNo,
    no: w.expressNo,
    tag: w.statusText,
    cls: w.statusCls,
    meta: (w.company || '—') + ' · ' + (w.receiverName || '—'),
    time: fmtTime(w.createdAt),
    raw: w,
    isWaybill: true,
  }
}

function eventsOfLevel(level) {
  return level === 'all' ? evRows.value : evRows.value.filter(e => e.level === level)
}
function openEvents(title, list, sub) {
  drawer.title = title
  drawer.subtitle = sub || (rangeLabel.value + ' · 共 ' + (list ? list.length : 0) + ' 条')
  drawer.kind = 'list'
  drawer.detail = null
  drawer.items = (list || []).map(evToItem)
  drawer.open = true
}
function openKpi(k) {
  if (k.key === 'waybills') {
    drawer.title = '运单明细'; drawer.subtitle = rangeLabel.value + ' · 共 ' + wbRows.value.length + ' 票'
    drawer.kind = 'list'; drawer.detail = null
    drawer.items = wbRows.value.map(wbToItem); drawer.open = true; return
  }
  if (k.key === 'signed') {
    const list = wbRows.value.filter(w => w.status === 'SIGNED')
    drawer.title = '已签收运单'; drawer.subtitle = rangeLabel.value + ' · 共 ' + list.length + ' 票'
    drawer.kind = 'list'; drawer.detail = null
    drawer.items = list.map(wbToItem); drawer.open = true; return
  }
  if (k.key === 'exceptions') { openEvents('全部异常事件', evRows.value); return }
  if (k.key === 'critical') { openEvents('严重等级事件', eventsOfLevel('critical')); return }
  if (k.key === 'rate') { openEvents('异常事件（异常率构成）', evRows.value); return }
  openEvents('今日实时下单', evRows.value, '实时下单量 ' + (traffic.value.totalCreated ?? 0) + ' 单（该指标为实时值，不随范围变化）')
}
function openWaybill(w) {
  drawer.title = '运单详情'
  drawer.subtitle = w.expressNo
  drawer.kind = 'detail'
  drawer.detail = {
    no: w.expressNo, tag: w.statusText, cls: w.statusCls,
    company: w.company, receiver: w.receiverName, time: fmtTime(w.createdAt),
    note: '',
  }
  drawer.open = true
}
function openEventDetail(e) {
  drawer.title = '异常事件详情'
  drawer.subtitle = fmtTime(e.time)
  drawer.kind = 'detail'
  drawer.detail = {
    no: e.expressNo || e.orderNo || '—',
    tag: levelLabel(e.level),
    cls: e.level === 'critical' ? 'st--danger' : e.level === 'warning' ? 'st--warn' : 'st--run',
    company: '—', receiver: e.userName || '—', time: fmtTime(e.time),
    note: (e.typeLabel ? '【' + e.typeLabel + '】' : '') + (e.detail || '') + (e.simulated ? '（演示数据）' : ''),
  }
  drawer.open = true
}
function onItemClick(it) {
  if (it.isWaybill) {
    drawer.title = '运单详情'; drawer.subtitle = it.no; drawer.kind = 'detail'
    drawer.detail = { no: it.no, tag: it.tag, cls: it.cls, company: it.raw.company, receiver: it.raw.receiverName, time: fmtTime(it.raw.createdAt), note: '' }
    return
  }
  openEventDetail(it.raw)
}

// ══════════ 自动滚动（表格 / 流水） ══════════
const wbScrollRef = ref(null)
const feedScrollRef = ref(null)
const autoOn = reactive({ wb: true, feed: true })
let scrollTimer = null

function tickScroll() {
  const wb = wbScrollRef.value
  if (wb && autoOn.wb && wb.scrollHeight > wb.clientHeight + 2) {
    wb.scrollTop += 1
    if (wb.scrollTop + wb.clientHeight >= wb.scrollHeight - 1) wb.scrollTop = 0
  }
  const feed = feedScrollRef.value
  if (feed && autoOn.feed && feed.scrollHeight > feed.clientHeight + 2) {
    feed.scrollTop += 1
    if (feed.scrollTop + feed.clientHeight >= feed.scrollHeight - 1) feed.scrollTop = 0
  }
}
function pauseAuto(k) { autoOn[k] = false }
function resumeAuto(k) { autoOn[k] = true }
function startAuto() { stopAuto(); scrollTimer = setInterval(tickScroll, 55) }
function stopAuto() { if (scrollTimer) { clearInterval(scrollTimer); scrollTimer = null } }

// ══════════ 数据加载 ══════════
const updatedText = computed(() => {
  if (!updatedAt.value) return '加载中…'
  const d = new Date(updatedAt.value)
  const p = (n) => String(n).padStart(2, '0')
  return `更新于 ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
})

async function load() {
  try {
    const [ev, wb, tf] = await Promise.all([
      adminApi.exceptionRecentPage(1, 500).catch(() => null),
      adminApi.waybillList(1, 300).catch(() => null),
      adminApi.trafficRealtime().catch(() => null),
    ])
    const evItems = (ev && ev.data && ev.data.items) || []
    allEvents.value = evItems
    const wbData = (wb && wb.data) || {}
    allWaybills.value = wbData.items || wbData.records || []
    traffic.value = (tf && tf.data) || {}
    updatedAt.value = Date.now()
  } catch (_) { /* 静默，下轮重试 */ }
}

async function simulate() {
  simulating.value = true
  try {
    await adminApi.simulateException()
    await load()
  } catch (_) { /* ignore */ } finally { simulating.value = false }
}

onMounted(() => {
  load()
  timer = setInterval(load, 15000)
  startAuto()
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
  stopAuto()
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
  animation: bsPanelIn .5s cubic-bezier(.22,.8,.3,1) both;
}
.bs-panel::before {
  content: ''; position: absolute; inset: 0; border-radius: 20px;
  background: radial-gradient(560px 260px at 100% 0%, rgba(245,158,11,0.11), transparent 60%),
              radial-gradient(500px 260px at 0% 100%, rgba(56,189,248,0.13), transparent 60%);
  pointer-events: none;
}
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
.bs-head { position: relative; display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; padding-bottom: 16px; border-bottom: 1px solid var(--line-neutral-strong); margin-bottom: 18px; }
.bs-head::after {
  content: ''; position: absolute; left: 0; bottom: -1px; width: 210px; height: 1px;
  background: linear-gradient(90deg, rgba(56,189,248,0.85), rgba(56,189,248,0));
  animation: headScan 6s ease-in-out infinite;
}
.bs-title__main {
  font-family: var(--font-display);
  font-size: 31px; font-weight: 600; letter-spacing: 8px; text-indent: 2px;
  background: linear-gradient(180deg, #ffffff 0%, #dfeaff 50%, #a5bde0 100%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
  filter: drop-shadow(0 0 26px rgba(110,175,255,0.3));
}
.bs-title__sub { margin-top: 9px; font-size: 11.5px; letter-spacing: 5px; color: var(--text-3, #8b98b8); }
.bs-head-right { display: flex; align-items: center; gap: 10px; font-size: 12px; color: var(--text-3, #8b98b8); letter-spacing: 1px; flex-wrap: wrap; justify-content: flex-end; }
.live-dot { width: 8px; height: 8px; border-radius: 50%; background: #34d399; box-shadow: 0 0 8px #34d399; animation: bsPulse 2s ease-in-out infinite; }
.live-text { font-weight: 700; letter-spacing: 2px; color: #34d399; }
.bs-updated { font-variant-numeric: tabular-nums; }
.bs-mini {
  background: rgba(255,255,255,0.05); border: 1px solid rgba(150,190,240,0.26); color: #cfe0ff;
  border-radius: 8px; padding: 5px 11px; font-size: 11.5px; cursor: pointer; letter-spacing: 1px;
  transition: background .2s, border-color .2s, color .2s;
}
.bs-mini:hover { background: rgba(56,189,248,0.16); border-color: rgba(120,200,255,0.5); color: #fff; }
@keyframes bsPulse { 0%, 100% { opacity: 1; } 50% { opacity: .35; } }
@keyframes headScan { 0%, 100% { width: 210px; opacity: .9; } 50% { width: 340px; opacity: .5; } }
@keyframes bsPanelIn { from { opacity: 0; transform: translateY(14px) scale(.995); } to { opacity: 1; transform: none; } }
@keyframes bsKpiIn { from { opacity: 0; transform: translateY(10px); } to { opacity: 1; transform: none; } }

/* 时间范围分段控件 */
.bs-range {
  display: inline-flex; padding: 3px; border-radius: 10px; gap: 2px;
  background: rgba(10,16,32,0.62); border: 1px solid rgba(150,190,240,0.22);
}
.rg {
  background: none; border: 0; color: var(--text-2); cursor: pointer;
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

/* 栅格 */
.bs-grid { display: grid; grid-template-columns: 5fr 6fr; grid-template-areas: "kpis table" "mid mid"; gap: 16px; }
.bs-kpis { grid-area: kpis; display: grid; grid-template-columns: repeat(3, 1fr); grid-template-rows: repeat(2, auto); align-content: start; gap: 12px; }

.kpi {
  position: relative; background: linear-gradient(160deg, rgba(26,38,64,0.70), rgba(12,18,34,0.66));
  border: 1px solid var(--line-neutral); border-radius: 14px; padding: 14px 16px 12px;
  transition: transform .25s ease, box-shadow .25s ease, border-color .25s ease; overflow: hidden;
  box-shadow: 0 10px 28px rgba(0,0,0,0.32), inset 0 1px 0 rgba(255,255,255,0.06);
  animation: bsKpiIn .42s cubic-bezier(.22,.8,.3,1) both;
}
.kpi:hover { transform: translateY(-4px); border-color: rgba(120,200,255,0.45); box-shadow: 0 18px 44px rgba(0,0,0,0.46), 0 0 0 1px rgba(56,189,248,0.20), 0 12px 36px rgba(56,189,248,0.16); }
.kpi--clickable { cursor: pointer; }
.kpi--clickable:active { transform: translateY(-1px) scale(.985); }
.kpi__top { display: flex; justify-content: space-between; align-items: center; }
.kpi__icon {
  width: 30px; height: 30px; display: grid; place-items: center; flex: 0 0 auto; border-radius: 9px;
  background: rgba(120,190,255,0.09); border: 1px solid rgba(150,200,255,0.22);
  box-shadow: inset 0 1px 0 rgba(255,255,255,0.10), 0 0 14px rgba(56,189,248,0.10);
}
.kpi__icon svg { width: 17px; height: 17px; fill: none; stroke: #9dd4ff; stroke-width: 1.5; stroke-linecap: round; stroke-linejoin: round; filter: drop-shadow(0 0 5px rgba(56,189,248,0.55)); }
.kpi__trend { font-size: 10px; letter-spacing: 1px; padding: 2px 8px; border-radius: 999px; }
.kpi__trend.up { color: #34d399; background: rgba(52, 211, 153, 0.12); }
.kpi__trend.down { color: #f59e0b; background: rgba(245, 158, 11, 0.12); }
.kpi__num { margin-top: 6px; font-size: 30px; font-weight: 800; font-variant-numeric: tabular-nums; line-height: 1; text-shadow: 0 2px 20px rgba(56,189,248,0.22); }
.kpi__val { background: linear-gradient(90deg, #ffffff 0%, #cdebff 55%, #7dd3fc 100%); -webkit-background-clip: text; background-clip: text; color: transparent; }
.kpi__unit { font-size: 12px; color: var(--text-3, #8b98b8); margin-left: 4px; }
.kpi__label { font-size: 11px; letter-spacing: 2px; color: var(--text-3, #8b98b8); margin-top: 3px; }
.kpi__more { margin-top: 6px; font-size: 10.5px; letter-spacing: 1.5px; color: #7dd3fc; opacity: 0; transform: translateX(-4px); transition: opacity .24s ease, transform .24s ease; }
.kpi--clickable:hover .kpi__more { opacity: 1; transform: translateX(0); }

/* 运单表（固定高度 + 上下滚动） */
.bs-table-card { grid-area: table; background: var(--surface-1); border: 1px solid var(--line-neutral); border-radius: 12px; padding: 14px 16px 8px; min-width: 0; display: flex; flex-direction: column; }
.bs-card-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 8px; }
.bs-card-title { font-size: 13px; font-weight: 700; letter-spacing: 2px; color: #dbe7ff; }
.bs-card-sub { font-size: 11px; color: var(--text-3, #8b98b8); }
.tbl-scroll { flex: 1; max-height: 330px; min-height: 260px; overflow-y: auto; scrollbar-gutter: stable; scrollbar-width: thin; scrollbar-color: rgba(120,190,255,0.35) transparent; }
.tbl-scroll::-webkit-scrollbar { width: 6px; }
.tbl-scroll::-webkit-scrollbar-thumb { background: rgba(120,190,255,0.3); border-radius: 3px; }
.bs-table { width: 100%; table-layout: fixed; border-collapse: separate; border-spacing: 0; font-size: 12.5px; }
.tbl-wrap { flex: 1; display: flex; flex-direction: column; min-height: 0; }
.tbl-head { flex: 0 0 auto; padding-right: 6px; }
.c-no { width: 27%; } .c-mid { width: 21%; } .c-prog { width: 31%; }
.bs-table thead th { background: #0c1326; box-shadow: 0 1px 0 rgba(150,190,240,0.18); text-align: left; font-size: 10.5px; letter-spacing: 2px; color: var(--text-3, #8b98b8); font-weight: 600; padding: 6px 8px; border-bottom: 1px solid var(--line-neutral-strong); }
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
.st--warn { color: #fbbf24; background: rgba(245, 158, 11, 0.14); }
.st--danger { color: #fca5a5; background: rgba(248, 113, 113, 0.14); }
.st--mute { color: #94a3b8; background: rgba(148, 163, 184, 0.12); }
.bs-empty { text-align: center; color: var(--text-3, #8b98b8); padding: 22px 0 !important; }
.bs-table tbody tr { transition: background .2s ease; }
.tr--clickable { cursor: pointer; }
.tr--clickable:hover td { background: rgba(56,189,248,0.10); }

/* 中部：等级 + 图表 */
.bs-mid { grid-area: mid; display: flex; flex-direction: column; gap: 14px; }
.lvl-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; }
.lvl {
  position: relative; padding: 12px 14px 14px; border-radius: 12px; cursor: pointer;
  background: linear-gradient(160deg, rgba(26,38,64,0.66), rgba(12,18,34,0.62));
  border: 1px solid var(--line-neutral);
  box-shadow: 0 10px 28px rgba(0,0,0,0.30), inset 0 1px 0 rgba(255,255,255,0.06);
  transition: transform .22s ease, border-color .22s ease, box-shadow .22s ease;
}
.lvl:hover { transform: translateY(-3px); border-color: rgba(120,200,255,0.42); box-shadow: 0 16px 38px rgba(0,0,0,0.44), 0 0 0 1px rgba(56,189,248,0.16); }
.lvl__k { font-size: 10.5px; letter-spacing: 1.6px; color: var(--text-3, #8b98b8); }
.lvl__n { margin-top: 6px; font-size: 26px; font-weight: 800; line-height: 1; color: #fff; }
.lvl__bar { margin-top: 10px; height: 5px; border-radius: 999px; background: rgba(255,255,255,0.07); overflow: hidden; }
.lvl__bar span { display: block; height: 100%; border-radius: 999px; transition: width .6s ease; }
.lvl--critical .lvl__bar span { background: linear-gradient(90deg, #f87171, #ef4444); }
.lvl--warning .lvl__bar span { background: linear-gradient(90deg, #fbbf24, #f59e0b); }
.lvl--info .lvl__bar span { background: linear-gradient(90deg, #38bdf8, #6366f1); }
.lvl--all .lvl__bar span { background: linear-gradient(90deg, #34d399, #6366f1); }
.lvl--critical .lvl__n { color: #fca5a5; }
.lvl--warning .lvl__n { color: #fbbf24; }
.lvl--info .lvl__n { color: #7dd3fc; }
.lvl--all .lvl__n { color: #6ee7b7; }

.bs-charts { display: grid; grid-template-columns: 6fr 5fr; gap: 14px; }
.chart { position: relative; background: var(--surface-1); border: 1px solid var(--line-neutral); border-radius: 12px; padding: 12px 14px; min-width: 0; }
.chart__title { display: flex; align-items: center; gap: 8px; font-size: 11.5px; letter-spacing: 1.6px; color: #b9c9e8; margin-bottom: 8px; }
.chart__meta { margin-left: auto; font-size: 10.5px; letter-spacing: 1px; color: #6b7c9e; }
.chart__meta b { color: #cfe0ff; font-variant-numeric: tabular-nums; }
.dot { width: 7px; height: 7px; border-radius: 50%; }
.dot--blue { background: #38bdf8; box-shadow: 0 0 8px #38bdf8; }
.dot--violet { background: #a78bfa; box-shadow: 0 0 8px #a78bfa; }
.chart__svg { width: 100%; height: 180px; display: block; }
.chart__svg .pt { cursor: pointer; transition: r .15s ease; }
.chart__svg .pt:hover { r: 5; }
.axis-x text { fill: #6b7c9e; font-size: 10px; letter-spacing: 1px; }
.chart__zero {
  position: absolute; inset: 36px 0 16px; display: grid; place-content: center;
  text-align: center; gap: 7px; pointer-events: none;
  background: radial-gradient(220px 90px at 50% 50%, rgba(56,189,248,0.06), transparent 70%);
}
.chart__zero-t { font-size: 13px; letter-spacing: 2px; color: #9fb2d8; }
.chart__zero-s { font-size: 11px; letter-spacing: 1.2px; color: #5f6f8e; }

.chart--bar .bars { display: flex; align-items: flex-end; justify-content: space-around; gap: 10px; height: 180px; padding-top: 6px; }
.bar { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 6px; cursor: pointer; height: 100%; }
.bar__count { font-size: 11px; color: #9fb2d8; }
.bar__rail { flex: 1; width: 100%; max-width: 46px; display: flex; align-items: flex-end; background: rgba(255,255,255,0.03); border-radius: 8px; overflow: hidden; }
.bar__fill { width: 100%; border-radius: 8px 8px 0 0; transition: height .6s cubic-bezier(.2,.8,.3,1); animation: barIn .6s ease both; }
@keyframes barIn { from { transform: scaleY(.2); opacity: .3; } to { transform: none; opacity: 1; } }
.bar__fill--critical { background: linear-gradient(180deg, #f87171, #b91c1c); }
.bar__fill--warning { background: linear-gradient(180deg, #fbbf24, #b45309); }
.bar__fill--info, .bar__fill--undefined { background: linear-gradient(180deg, #38bdf8, #4338ca); }
.bar__label { font-size: 10.5px; color: var(--text-3, #8b98b8); letter-spacing: .5px; white-space: nowrap; }
.bar:hover .bar__label { color: #fff; }

/* 光轨条 */
.bs-route-card { grid-area: route; display: flex; align-items: center; gap: 18px; min-height: 150px;
  background: var(--surface-1); border: 1px solid var(--line-neutral); border-radius: 12px; padding: 16px 22px; }
.bs-route-ico {
  width: 46px; height: 46px; flex: 0 0 auto; display: grid; place-items: center; border-radius: 12px;
  background: rgba(120,190,255,0.07); border: 1px solid rgba(150,200,255,0.20); box-shadow: inset 0 1px 0 rgba(255,255,255,0.08);
}
.bs-route-ico svg { width: 26px; height: 26px; fill: none; stroke: #8fc9ff; stroke-width: 1.3; stroke-linecap: round; stroke-linejoin: round; filter: drop-shadow(0 0 7px rgba(56,189,248,0.55)); }
.bs-route-k { font-size: 11px; letter-spacing: 2px; color: var(--text-3, #8b98b8); }
.bs-route-v { font-size: 18px; font-weight: 800; color: #fff; }
.bs-route-line { flex: 1; height: 84px; min-width: 0; }
.bs-route-zero { flex: 1; text-align: center; font-size: 12px; letter-spacing: 2.5px; color: #5f6f8e; align-self: center; }
.route-dot { filter: drop-shadow(0 0 5px rgba(103, 232, 249, 0.9)); animation: dotPulse 2.4s ease-in-out infinite; }
@keyframes dotPulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.4; } }
.bs-route-right { text-align: right; }
.bs-route-cap { font-size: 10.5px; color: var(--text-3, #8b98b8); margin-top: 2px; }

/* 异常流水 */
.bs-feed { margin-top: 16px; padding-top: 16px; border-top: 1px solid rgba(150,185,235,0.14); }
.feed-scroll { max-height: 260px; overflow-y: auto; scrollbar-width: thin; scrollbar-color: rgba(120,190,255,0.35) transparent; }
.feed-scroll::-webkit-scrollbar { width: 6px; }
.feed-scroll::-webkit-scrollbar-thumb { background: rgba(120,190,255,0.3); border-radius: 3px; }
.feed-item {
  position: relative; display: flex; align-items: flex-start; gap: 10px;
  padding: 10px 26px 10px 12px; border-radius: 10px; cursor: pointer;
  border: 1px solid transparent; transition: background .2s ease, border-color .2s ease;
}
.feed-item:hover { background: rgba(56,189,248,0.07); border-color: rgba(120,200,255,0.24); }
.fi-dot { width: 7px; height: 7px; border-radius: 50%; margin-top: 6px; flex: 0 0 auto; }
.fi--critical { background: #f87171; box-shadow: 0 0 8px #f87171; }
.fi--warning { background: #fbbf24; box-shadow: 0 0 8px #fbbf24; }
.fi--info { background: #38bdf8; box-shadow: 0 0 8px #38bdf8; }
.fi-body { min-width: 0; flex: 1; }
.fi-top { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 11.5px; }
.fi-level { padding: 1px 7px; border-radius: 999px; }
.fi-level.fi--critical { color: #fca5a5; background: rgba(248,113,113,0.14); box-shadow: none; }
.fi-level.fi--warning { color: #fbbf24; background: rgba(245,158,11,0.14); box-shadow: none; }
.fi-level.fi--info { color: #7dd3fc; background: rgba(56,189,248,0.12); box-shadow: none; }
.fi-type { color: #cfe0ff; letter-spacing: 1px; }
.fi-no { color: #8fa5c8; }
.fi-time { margin-left: auto; color: #6b7c9e; font-variant-numeric: tabular-nums; }
.fi-txt { margin-top: 3px; font-size: 12px; color: #a9bad8; line-height: 1.6; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fi-arrow { position: absolute; right: 10px; top: 50%; transform: translateY(-50%); color: rgba(125,205,255,0.5); }

/* 抽屉 */
.drw-mask {
  position: fixed; inset: 0; z-index: 2200; display: flex; justify-content: flex-end;
  background: rgba(2, 6, 18, 0.62); backdrop-filter: blur(6px); -webkit-backdrop-filter: blur(6px);
  animation: drwMaskIn .24s ease both;
}
@keyframes drwMaskIn { from { opacity: 0; } to { opacity: 1; } }
.drw-panel {
  width: 600px; max-width: 94vw; height: 100%; display: flex; flex-direction: column;
  background: linear-gradient(180deg, rgba(13,21,42,0.97) 0%, rgba(7,11,24,0.98) 100%);
  border-left: 1px solid rgba(158,195,245,0.24);
  box-shadow: -34px 0 90px rgba(0,0,0,0.62), inset 1px 0 0 rgba(255,255,255,0.05);
  animation: drwPanelIn .32s cubic-bezier(.22,.8,.3,1) both;
}
@keyframes drwPanelIn { from { transform: translateX(28px); opacity: .4; } to { transform: none; opacity: 1; } }
.drw { display: flex; flex-direction: column; height: 100%; min-height: 0; color: #e8eefc; }
.drw-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; padding: 18px 20px 14px; border-bottom: 1px solid rgba(150,190,240,0.18); background: linear-gradient(180deg, rgba(12,20,40,0.94), rgba(8,12,26,0.55)); }
.drw-head-l { display: flex; align-items: center; gap: 10px; min-width: 0; }
.drw-back { background: rgba(255,255,255,0.06); border: 1px solid rgba(150,190,240,0.26); color: #cfe0ff; border-radius: 8px; padding: 4px 10px; font-size: 12px; cursor: pointer; white-space: nowrap; transition: background .2s, border-color .2s, color .2s; }
.drw-back:hover { background: rgba(56,189,248,0.16); border-color: rgba(120,200,255,0.5); color: #fff; }
.drw-title { font-family: var(--font-display); font-size: 19px; letter-spacing: 4px; color: #fff; text-shadow: 0 0 18px rgba(120,180,255,0.28); }
.drw-sub { margin-top: 5px; font-size: 11.5px; letter-spacing: 1.5px; color: #8b98b8; }
.drw-close { flex: 0 0 auto; width: 30px; height: 30px; border-radius: 8px; cursor: pointer; background: rgba(255,255,255,0.05); border: 1px solid rgba(150,190,240,0.22); color: #cbd8f2; font-size: 18px; line-height: 1; display: grid; place-items: center; transition: background .2s, border-color .2s, color .2s; }
.drw-close:hover { background: rgba(248,113,113,0.18); border-color: rgba(248,113,113,0.45); color: #fff; }
.drw-body { flex: 1; overflow: auto; padding: 14px 16px 24px; }
.drw-empty { padding: 44px 0; text-align: center; color: #8b98b8; font-size: 13px; letter-spacing: 1px; }
@keyframes drwItemIn { from { opacity: 0; transform: translateX(10px); } to { opacity: 1; transform: none; } }
.drw-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px; }
.drw-item { position: relative; padding: 12px 30px 12px 14px; border-radius: 12px; cursor: pointer;
  background: linear-gradient(160deg, rgba(24,36,64,0.72), rgba(10,16,32,0.66));
  border: 1px solid rgba(150,190,240,0.16); animation: drwItemIn .32s ease both;
  transition: border-color .22s ease, transform .22s ease, box-shadow .22s ease; }
.drw-item:hover { border-color: rgba(120,200,255,0.45); transform: translateX(-3px); box-shadow: 0 10px 26px rgba(0,0,0,0.42), 0 0 0 1px rgba(56,189,248,0.14); }
.di-top { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.di-no { font-size: 13px; color: #dbe7ff; }
.di-meta { margin-top: 8px; display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 11.5px; color: #8b98b8; }
.di-arrow { position: absolute; right: 11px; bottom: 12px; color: rgba(125,205,255,0.5); font-size: 15px; }
.drw-card { display: grid; grid-template-columns: 76px 1fr 76px 1fr; gap: 10px 12px; align-items: center; padding: 15px 16px; border-radius: 12px;
  background: linear-gradient(160deg, rgba(24,36,64,0.72), rgba(10,16,32,0.66)); border: 1px solid rgba(150,190,240,0.16); }
.dc-k { font-size: 11px; letter-spacing: 1.5px; color: #8b98b8; }
.dc-v { font-size: 13px; color: #dbe7ff; }
.drw-note { margin-top: 14px; padding: 12px 14px; border-radius: 10px; font-size: 12.5px; line-height: 1.7; color: #b9cbe8;
  background: rgba(56,189,248,0.06); border: 1px solid rgba(56,189,248,0.18); }

@media (max-width: 1100px) {
  .bs-grid { grid-template-columns: 1fr; grid-template-areas: "kpis" "table" "mid"; }
  .bs-charts { grid-template-columns: 1fr; }
  .lvl-row { grid-template-columns: repeat(2, 1fr); }
}
/* 滚动容器顶部渐隐：遮住“被裁切的首行”，避免看起来像表头被穿透 */
.tbl-scroll { mask-image: linear-gradient(180deg, transparent 0, #000 14px); -webkit-mask-image: linear-gradient(180deg, transparent 0, #000 14px); }
</style>
