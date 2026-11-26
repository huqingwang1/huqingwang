<template>
  <div class="simulator">

    <!-- 顶部状态卡 ============================================== -->
    <div class="panel hero">
      <div class="hero-row">
        <div class="status-block">
          <div class="status-led">
            <span class="led-dot" :class="state.enabled ? 'on' : 'off'" />
            <span class="led-text">{{ state.enabled ? '运行中' : '已停止' }}</span>
          </div>
          <div class="status-meta">
            <div class="meta-line"><b>{{ state.ratePerHour ?? 0 }}</b> 条/小时</div>
            <div class="meta-sub">本次会话已推 <b>{{ state.sessionInjected ?? 0 }}</b> · 累计 <b>{{ state.totalInjected ?? 0 }}</b></div>
          </div>
        </div>
        <div class="head-spacer" />
        <el-switch
          v-model="state.enabled"
          class="big-switch"
          :loading="toggling"
          :active-color="'#34d399'"
          :inactive-color="'#475569'"
          @change="onToggle"
        />
      </div>
      <div class="hero-stats">
        <div class="hs-cell">
          <div class="hs-label">本会话注入</div>
          <div class="hs-val">{{ state.sessionInjected ?? 0 }} <span class="hs-unit">条</span></div>
        </div>
        <div class="hs-cell">
          <div class="hs-label">累计注入</div>
          <div class="hs-val">{{ state.totalInjected ?? 0 }} <span class="hs-unit">条</span></div>
        </div>
        <div class="hs-cell">
          <div class="hs-label">当前速率</div>
          <div class="hs-val">{{ state.ratePerHour ?? 0 }} <span class="hs-unit">条/h</span></div>
        </div>
        <div class="hs-cell">
          <div class="hs-label">运行时长</div>
          <div class="hs-val">{{ uptimeLabel }} <span class="hs-unit">{{ state.enabled ? '持续运行' : '尚未启动' }}</span></div>
        </div>
        <div class="hs-cell">
          <div class="hs-label">上次注入</div>
          <div class="hs-val small">{{ lastInjectTime }}</div>
        </div>
        <div class="hs-cell">
          <div class="hs-label">缓存事件</div>
          <div class="hs-val">{{ cacheSummary }}</div>
        </div>
      </div>
    </div>

    <!-- 真实业务流量 ============================================== -->
    <div class="panel realtraffic-panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">真实业务流量（压测实时可见）</div>
          <div class="panel-sub">数据来自 RocketMQ 真实订单事件 → Redis 实时计数，非模拟数据</div>
        </div>
        <div class="head-spacer" />
        <el-button class="ops-btn" :loading="trafficLoading" size="small" @click="loadTraffic">
          <span v-if="!trafficLoading" class="ops-btn__icon">↻</span>刷 新
        </el-button>
      </div>
      <div class="rt-stats">
        <div class="rt-cell">
          <div class="rt-label">累计创建运单</div>
          <div class="rt-val">{{ traffic?.totalCreated ?? 0 }} <span class="rt-unit">单</span></div>
        </div>
        <div class="rt-cell">
          <div class="rt-label">实时 TPS（近60s/秒）</div>
          <div class="rt-val acc">{{ traffic?.tps ?? 0 }}</div>
        </div>
        <div class="rt-cell">
          <div class="rt-label">当前分钟速率</div>
          <div class="rt-val">{{ traffic?.lastMinuteRate ?? 0 }} <span class="rt-unit">单/min</span></div>
        </div>
        <div class="rt-cell">
          <div class="rt-label">峰值分钟速率</div>
          <div class="rt-val">{{ traffic?.peakMinuteRate ?? 0 }} <span class="rt-unit">单/min</span></div>
        </div>
      </div>
      <div v-if="traffic && !traffic.available" class="ana-err">实时指标不可用：{{ traffic.reason }}</div>
      <svg v-if="rtBars.length" :viewBox="`0 0 680 ${rtTrendH + 28}`" class="rt-svg" preserveAspectRatio="none">
        <g v-for="(b,i) in rtBars" :key="b.minute">
          <rect :x="12 + i*rtStep" :y="rtTrendH - b.h" :width="rtBarW" :height="Math.max(b.h,0)" rx="2" fill="url(#rtGrad)">
            <title>{{ b.minute }} · {{ b.count }} 单</title>
          </rect>
          <text v-if="i % 3 === 0" :x="12 + i*rtStep + rtBarW/2" :y="rtTrendH + 14" class="rt-x">{{ b.minute }}</text>
        </g>
        <defs><linearGradient id="rtGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#34d399"/><stop offset="100%" stop-color="#22d3ee"/></linearGradient></defs>
      </svg>
      <div v-else-if="traffic && traffic.available" class="ana-empty">暂无真实流量，运行压测脚本后这里会实时上涨</div>
    </div>

    <!-- 速率控制 ============================================== -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">速率设置</div>
          <div class="panel-sub">设置模拟器每小时推送多少异常事件</div>
        </div>
        <div class="head-spacer" />
        <el-button class="ops-btn" :loading="loading" size="small" @click="load">
          <span v-if="!loading" class="ops-btn__icon">↻</span>刷 新
        </el-button>
      </div>

      <div class="rate-row">
        <el-slider
          v-model="rateInput"
          :min="0" :max="7200" :step="10"
          :show-tooltip="true" :format-tooltip="(v) => v + ' 条/h'"
          class="rate-slider"
        />
        <div class="rate-input">
          <el-input-number
            v-model="rateInput"
            :min="0" :max="100000" :step="10"
            controls-position="right"
            size="small"
          />
          <span class="rate-unit">条/小时</span>
        </div>
      </div>

      <div class="preset-row">
        <span class="preset-label">预设：</span>
        <el-button
          v-for="p in presets" :key="p.value"
          class="chip-btn" :class="{ active: rateInput === p.value }"
          size="small" @click="rateInput = p.value"
        >
          <span class="chip-icon">{{ p.icon }}</span>{{ p.label }}
        </el-button>
      </div>

      <div class="apply-row">
        <el-button class="primary-btn" :loading="applying" @click="applyRate">
          <span class="ops-btn__icon">⚡</span>应用速率
        </el-button>
        <span class="apply-hint">
          当前生效：<b>{{ state.ratePerHour ?? 0 }}</b> 条/h
          <span v-if="deltaBadge" class="badge">{{ deltaBadge }}</span>
        </span>
      </div>
    </div>

    <!-- 立即注入 ============================================== -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">立即注入</div>
          <div class="panel-sub">无论开关状态，都会立刻追加到监控缓存（折线/柱状/流水实时看到）</div>
        </div>
      </div>

      <div class="inject-row">
        <div class="inject-field">
          <label>批量条数</label>
          <el-input-number v-model="injectN" :min="1" :max="1000" :step="1" size="small" />
        </div>
        <div class="inject-field">
          <label>异常类型（不选则随机）</label>
          <el-select v-model="injectType" placeholder="随机类型" clearable size="small" style="width: 180px">
            <el-option v-for="t in typeOptions" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </div>
        <el-button class="primary-btn" :loading="injecting" @click="injectNow">
          <span class="ops-btn__icon">⚡</span>立 即 注 入
        </el-button>
      </div>
    </div>

    <!-- 销毁区 ============================================== -->
    <div class="panel danger-panel">
      <div class="panel-head">
        <div>
          <div class="panel-title danger">危险操作</div>
          <div class="panel-sub">清空监控缓存：折线/柱状/通知流水全部归零，仅清内存，不会影响真实业务数据</div>
        </div>
      </div>
      <el-button class="danger-btn" :loading="clearing" @click="confirmClear">
        <span class="ops-btn__icon">⌫</span>清空历史数据
      </el-button>
    </div>

    <!-- 模拟数据分析 ============================================== -->
    <div class="panel analysis-panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">模拟数据分析</div>
          <div class="panel-sub">测试完一批数据后，这里自动分析出"模拟数据"的分布、趋势与每次测试会话</div>
        </div>
        <div class="head-spacer" />
        <el-switch
          v-model="autoAnalyze"
          class="auto-switch"
          active-text="自动刷新"
          inactive-text="手动"
          @change="onAutoAnalyze"
        />
        <el-button class="ops-btn" :loading="analyzing" size="small" @click="refreshAnalysis">
          <span v-if="!analyzing" class="ops-btn__icon">↻</span>析 分
        </el-button>
      </div>

      <!-- 概览卡 -->
      <div class="ana-cards">
        <div class="ana-card">
          <div class="ana-label">模拟数据总量</div>
          <div class="ana-val">{{ ana.summary?.simulated ?? 0 }} <span class="ana-unit">条</span></div>
        </div>
        <div class="ana-card">
          <div class="ana-label">模拟占比</div>
          <div class="ana-val">{{ ana.summary?.simPct ?? 0 }}<span class="ana-unit">%</span></div>
          <div class="ana-sub">真实异常 {{ ana.summary?.real ?? 0 }} 条</div>
        </div>
        <div class="ana-card">
          <div class="ana-label">测试会话数</div>
          <div class="ana-val">{{ ana.sessions?.length ?? 0 }} <span class="ana-unit">次</span></div>
        </div>
        <div class="ana-card">
          <div class="ana-label">模拟等级分布</div>
          <div class="ana-levels">
            <span class="lv lv-c">危 {{ ana.data?.simLevel?.critical ?? 0 }}</span>
            <span class="lv lv-w">警 {{ ana.data?.simLevel?.warning ?? 0 }}</span>
            <span class="lv lv-i">信 {{ ana.data?.simLevel?.info ?? 0 }}</span>
          </div>
        </div>
      </div>

      <div v-if="anaErr" class="ana-err">分析加载失败：{{ anaErr }}</div>

      <!-- 类型分布 + 24h 趋势 -->
      <div class="ana-grid">
        <div class="ana-box">
          <div class="ana-box-title">模拟数据 · 异常类型分布</div>
          <div v-if="!simByType.length" class="ana-empty">暂无模拟数据，先去上方注入或开启模拟器</div>
          <div v-for="t in simByType" :key="t.label" class="bar-row">
            <span class="bar-label">{{ t.label }}</span>
            <div class="bar-track">
              <div class="bar-fill" :style="{ width: (t.pct || 0) + '%' }" />
            </div>
            <span class="bar-num">{{ t.count }}</span>
          </div>
        </div>

        <div class="ana-box">
          <div class="ana-box-title">模拟数据 · 24 小时趋势</div>
          <div v-if="!simHourlyBars.length" class="ana-empty">暂无趋势数据</div>
          <svg v-else :viewBox="`0 0 680 ${trendH + 34}`" class="trend-svg" preserveAspectRatio="none">
            <g v-for="(b, i) in simHourlyBars" :key="b.hourKey">
              <rect
                :x="12 + i * barStep"
                :y="trendH - b.h"
                :width="barW"
                :height="Math.max(b.h, 0)"
                rx="2"
                fill="url(#simGrad)"
              >
                <title>{{ b.hour }} · {{ b.total }} 条</title>
              </rect>
              <text
                v-if="i % 6 === 0"
                :x="12 + i * barStep + barW / 2"
                :y="trendH + 16"
                class="trend-x"
              >{{ b.hour }}</text>
            </g>
            <defs>
              <linearGradient id="simGrad" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="#a78bfa" />
                <stop offset="100%" stop-color="#38bdf8" />
              </linearGradient>
            </defs>
          </svg>
        </div>
      </div>

      <!-- 测试会话 -->
      <div class="ana-box sessions-box">
        <div class="ana-box-title">测试会话记录（每次开启 / 手动注入批次）</div>
        <div v-if="!ana.sessions || !ana.sessions.length" class="ana-empty">还没有测试会话</div>
        <table v-else class="ana-table">
          <thead>
            <tr>
              <th>会话</th><th>开始时间</th><th>结束时间</th><th>时长</th><th>设定速率</th><th>注入数</th><th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in pagedSessions" :key="s.id">
              <td class="mono">{{ (s.id || '').slice(-6) }}</td>
              <td>{{ fmtSimTime(s.startedAt) }}</td>
              <td>{{ s.endedAt ? fmtSimTime(s.endedAt) : '—' }}</td>
              <td>{{ sessionDuration(s) }}</td>
              <td>{{ s.ratePerHour ?? 0 }} 条/h</td>
              <td><b>{{ s.injected ?? 0 }}</b></td>
              <td>
                <span class="tag" :class="s.running ? 'tag-on' : 'tag-off'">
                  {{ s.running ? '进行中' : '已结束' }}
                </span>
              </td>
            </tr>
          </tbody>
        </table>
        <el-pagination
          class="ana-pager"
          background small
          layout="total, prev, pager, next"
          :total="(ana.sessions || []).length"
          :page-size="sessionSize"
          :current-page="sessionPage"
          @current-change="onSessionPage"
        />
      </div>

      <!-- 模拟数据明细 -->
      <div class="ana-box">
        <div class="ana-box-title row">
          <span>模拟数据明细</span>
          <div class="head-spacer" />
          <el-select v-model="simTypeFilter" placeholder="全部类型" clearable size="small" style="width: 150px" @change="onSimTypeChange">
            <el-option v-for="t in typeOptions" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </div>
        <div v-if="!simEventsList.length" class="ana-empty">暂无模拟数据明细</div>
        <table v-else class="ana-table">
          <thead>
            <tr><th>时间</th><th>运单号</th><th>类型</th><th>等级</th><th>详情</th><th>收件人</th></tr>
          </thead>
          <tbody>
            <tr v-for="e in simEventsList" :key="e.id">
              <td class="mono">{{ fmtSimTime(e.time) }}</td>
              <td class="mono">{{ e.expressNo }}</td>
              <td>{{ e.typeLabel }}</td>
              <td><span class="lv" :class="levelClass(e.level)">{{ levelText(e.level) }}</span></td>
              <td class="detail-cell">{{ e.detail }}</td>
              <td>{{ e.userName || '—' }}</td>
            </tr>
          </tbody>
        </table>
        <el-pagination
          class="ana-pager"
          background small
          layout="total, sizes, prev, pager, next"
          :total="simEventsTotal"
          :page-size="simEventsSize"
          :current-page="simEventsPage"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="onSimEventsPage"
          @size-change="onSimEventsSize"
        />
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api'

const state = ref({
  enabled: false,
  ratePerHour: 450,
  sessionInjected: 0,
  totalInjected: 0,
  lastStartedAt: null,
  lastStoppedAt: null,
  lastInjectedAt: null,
  lastInjectedDesc: null,
  uptimeSeconds: 0,
  cache: { totalEvents: 0, criticalCount: 0, warningCount: 0, infoCount: 0, hourlySlotCount: 0, recentFeedCount: 0, detailCount: 0 }
})

const loading = ref(false)
const toggling = ref(false)
const applying = ref(false)
const injecting = ref(false)
const clearing = ref(false)
const rateInput = ref(450)
const injectN = ref(5)
const injectType = ref(null)
const now = ref(Date.now())

/* —— 真实业务流量（RocketMQ 真实事件 → Redis 实时计数） —— */
const traffic = ref(null)
const trafficLoading = ref(false)
let trafficTimer = null
const rtTrendH = 110
const rtBarW = 30
const rtStep = (680 - 24) / 15
const rtBars = computed(() => {
  const arr = traffic.value?.series || []
  const max = Math.max(1, ...arr.map(r => r.count || 0))
  return arr.map(r => ({ minute: r.minute, count: r.count || 0, h: Math.round((r.count || 0) / max * rtTrendH) }))
})
async function loadTraffic() {
  trafficLoading.value = true
  try {
    const r = await adminApi.trafficRealtime()
    traffic.value = r.data || r
  } catch (e) {
    traffic.value = { available: false, reason: e.response?.data?.message || e.message }
  } finally {
    trafficLoading.value = false
  }
}

const typeOptions = [
  { value: 'DELAY',   label: '延误 / 中转滞留' },
  { value: 'DAMAGE',  label: '破损 / 挤压' },
  { value: 'LOST',    label: '丢件 / 网点反馈' },
  { value: 'REJECT',  label: '拒签 / 拒收' },
  { value: 'ADDRESS', label: '地址异常 / 错误' },
  { value: 'OTHER',   label: '其他 / 签收异常' }
]

const presets = [
  { value: 0,    label: '停 止 (0)',       icon: '⏸' },
  { value: 10,   label: '10 条/h',          icon: '🐢' },
  { value: 60,   label: '60 条/h',          icon: '🚶' },
  { value: 450,  label: '450 条/h (默认)',  icon: '🏃' },
  { value: 1800, label: '1800 条/h',        icon: '🚗' },
  { value: 3600, label: '3600 条/h',        icon: '🚄' },
  { value: 7200, label: '7200 条/h (压力)', icon: '🚀' }
]

/* —— 模拟数据分析 —— */
const ana = ref({ simulator: {}, sessions: [], data: { summary: {}, simLevel: {}, simByType: [], simHourly: [] } })
const analyzing = ref(false)
const anaErr = ref('')
const simEventsList = ref([])
const simTypeFilter = ref(null)
const autoAnalyze = ref(false)
let anaTimer = null

const trendH = 130
const barW = 18
const barStep = (680 - 24) / 24

const simByType = computed(() => ana.value?.data?.simByType || [])
const simHourly = computed(() => ana.value?.data?.simHourly || [])
const simHourlyBars = computed(() => {
  const arr = simHourly.value
  const max = Math.max(1, ...arr.map(r => r.total || 0))
  return arr.map(r => ({
    hourKey: r.hourKey,
    hour: r.hour,
    total: r.total || 0,
    h: Math.round((r.total || 0) / max * trendH)
  }))
})

/* —— 明细分页（服务端）/ 会话分页（客户端） —— */
const simEventsPage = ref(1)
const simEventsSize = ref(20)
const simEventsTotal = ref(0)
const simEventsLoading = ref(false)
const sessionPage = ref(1)
const sessionSize = ref(10)
const pagedSessions = computed(() => {
  const all = ana.value.sessions || []
  const from = (sessionPage.value - 1) * sessionSize.value
  return all.slice(from, from + sessionSize.value)
})

async function loadSimEvents() {
  simEventsLoading.value = true
  try {
    const r = await adminApi.simulatorEvents(
      simEventsPage.value, simEventsSize.value, simTypeFilter.value || undefined)
    const d = r.data || r
    simEventsList.value = d.items || []
    simEventsTotal.value = d.total || 0
  } catch (e) {
    anaErr.value = e.response?.data?.message || e.message
  } finally {
    simEventsLoading.value = false
  }
}

function onSimTypeChange() {
  simEventsPage.value = 1
  loadSimEvents()
}
function onSimEventsPage(p) { simEventsPage.value = p; loadSimEvents() }
function onSimEventsSize(s) { simEventsSize.value = s; simEventsPage.value = 1; loadSimEvents() }
function onSessionPage(p) { sessionPage.value = p }

let timer = null

onMounted(async () => {
  await load()
  timer = setInterval(() => { now.value = Date.now() }, 1000)
  refreshAnalysis()
  loadSimEvents()
  loadTraffic()
  trafficTimer = setInterval(loadTraffic, 2000)
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
  if (anaTimer) clearInterval(anaTimer)
  if (trafficTimer) clearInterval(trafficTimer)
})

async function refreshAnalysis() {
  analyzing.value = true
  anaErr.value = ''
  try {
    const a = await adminApi.simulatorAnalysis()
    ana.value = a.data || a
    sessionPage.value = 1
  } catch (e) {
    anaErr.value = e.response?.data?.message || e.message
  } finally {
    analyzing.value = false
  }
}

function onAutoAnalyze(v) {
  if (v) {
    anaTimer = setInterval(refreshAnalysis, 15000)
  } else if (anaTimer) {
    clearInterval(anaTimer)
    anaTimer = null
  }
}

function fmtSimTime(s) {
  if (!s) return '—'
  const d = new Date(s)
  if (isNaN(d.getTime())) return s
  return d.toLocaleString('zh-CN', { hour12: false, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

function sessionDuration(s) {
  if (!s.startedAt) return '—'
  const start = Date.parse(s.startedAt)
  const end = s.endedAt ? Date.parse(s.endedAt) : Date.now()
  const sec = Math.max(0, Math.floor((end - start) / 1000))
  if (sec < 60) return sec + ' 秒'
  if (sec < 3600) return Math.floor(sec / 60) + ' 分'
  return Math.floor(sec / 3600) + ' 时 ' + Math.floor((sec % 3600) / 60) + ' 分'
}

function levelClass(lv) {
  return lv === 'critical' ? 'lv-c' : lv === 'warning' ? 'lv-w' : 'lv-i'
}
function levelText(lv) {
  return lv === 'critical' ? '严重' : lv === 'warning' ? '警告' : '提示'
}

async function load() {
  loading.value = true
  try {
    const r = await adminApi.simulatorStatus()
    state.value = r.data || r
    rateInput.value = state.value.ratePerHour ?? 450
  } catch (e) {
    ElMessage.error('状态加载失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

async function onToggle(v) {
  toggling.value = true
  try {
    const r = await adminApi.simulatorUpdate({ enabled: v })
    state.value = r.data || r
    rateInput.value = state.value.ratePerHour ?? 0
    ElMessage.success(v ? '已启动：心跳持续推送' : '已停止：保留当前缓存')
  } catch (e) {
    state.value.enabled = !v // 回滚 UI
    ElMessage.error('切换失败：' + (e.response?.data?.message || e.message))
  } finally {
    toggling.value = false
  }
}

async function applyRate() {
  applying.value = true
  try {
    const r = await adminApi.simulatorUpdate({ ratePerHour: rateInput.value })
    state.value = r.data || r
    ElMessage.success(`速率已更新为 ${state.value.ratePerHour} 条/h`)
  } catch (e) {
    ElMessage.error('应用失败：' + (e.response?.data?.message || e.message))
  } finally {
    applying.value = false
  }
}

async function injectNow() {
  injecting.value = true
  try {
    const r = await adminApi.simulatorInject(injectN.value, injectType.value || undefined)
    state.value = r.data?.status || state.value
    const cnt = r.data?.count ?? injectN.value
    const last = r.data?.lastDesc || ''
    ElMessage.success(`已注入 ${cnt} 条 · ${last}`)
    // 顺带刷新一下 cache 统计
    load()
  } catch (e) {
    ElMessage.error('注入失败：' + (e.response?.data?.message || e.message))
  } finally {
    injecting.value = false
  }
}

async function confirmClear() {
  try {
    await ElMessageBox.confirm(
      '确定清空监控缓存吗？折线/柱状/通知流水会立即归零。',
      '清空历史数据',
      { type: 'warning', confirmButtonText: '清 空', cancelButtonText: '取 消', confirmButtonClass: 'el-button--danger' }
    )
  } catch { return }
  clearing.value = true
  try {
    const r = await adminApi.simulatorClearHistory()
    state.value = r.data || r
    ElMessage.success('已清空')
    load()
  } catch (e) {
    ElMessage.error('清空失败：' + (e.response?.data?.message || e.message))
  } finally {
    clearing.value = false
  }
}

/* —— 派生显示 —— */

const uptimeLabel = computed(() => {
  if (!state.value.enabled) return state.value.uptimeSeconds ? fmtDuration(state.value.uptimeSeconds) : '—'
  if (state.value.lastStartedAt) {
    const startMs = Date.parse(state.value.lastStartedAt)
    return fmtDuration(Math.max(0, Math.floor((now.value - startMs) / 1000)))
  }
  return '—'
})

const lastInjectTime = computed(() => {
  if (!state.value.lastInjectedAt) return '—'
  const t = new Date(state.value.lastInjectedAt)
  return t.toLocaleTimeString('zh-CN', { hour12: false })
})

const cacheSummary = computed(() => {
  const c = state.value.cache
  if (!c) return '—'
  return `${c.totalEvents} 条 · ${c.hourlySlotCount} 时段`
})

const deltaBadge = computed(() => {
  const cur = state.value.ratePerHour ?? 0
  const want = rateInput.value
  if (cur === want) return ''
  const diff = want - cur
  return diff > 0 ? `+${diff} 待生效` : `${diff} 待生效`
})

function fmtDuration(sec) {
  if (sec < 60) return `${sec} 秒`
  if (sec < 3600) return `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  return `${h} 时 ${m} 分`
}
</script>

<style scoped>
.simulator { display: flex; flex-direction: column; gap: 22px; }
.panel { position: relative;
  background: linear-gradient(180deg, rgba(15,23,42,0.72), rgba(10,14,26,0.72));
  border: 1px solid var(--line); border-radius: 14px; padding: 18px 20px 20px; backdrop-filter: blur(8px); -webkit-backdrop-filter: blur(8px); }
.panel::before { content: ''; position: absolute; left: 0; top: 16px; bottom: 16px; width: 3px; border-radius: 0 3px 3px 0;
  background: linear-gradient(180deg, var(--accent-1), var(--accent-2)); }

.panel-head { display: flex; align-items: center; gap: 12px; margin-bottom: 14px; }
.head-spacer { flex: 1; }
.panel-title { color: #fff; font-size: 15px; font-weight: 700; letter-spacing: 2px; }
.panel-title.danger { color: #fca5a5; }
.panel-sub { color: var(--text-3); font-size: 11px; margin-top: 3px; letter-spacing: 1px; }

/* ===== 顶部 hero ===== */
.hero { padding-top: 22px; padding-bottom: 16px; }
.hero-row { display: flex; align-items: center; gap: 18px; }
.status-block { display: flex; align-items: center; gap: 18px; }
.status-led { display: flex; align-items: center; gap: 10px; padding: 10px 16px;
  background: rgba(2,6,23,0.55); border: 1px solid var(--line); border-radius: 12px; min-width: 130px; }
.led-dot { width: 14px; height: 14px; border-radius: 50%; display: inline-block; }
.led-dot.on  { background: #34d399; box-shadow: 0 0 0 4px rgba(52,211,153,0.22), 0 0 14px rgba(52,211,153,0.6); animation: pulse 1.6s ease-in-out infinite; }
.led-dot.off { background: #475569; box-shadow: inset 0 0 0 3px rgba(2,6,23,0.5); }
@keyframes pulse { 0%,100% { transform: scale(1); opacity: 1; } 50% { transform: scale(1.18); opacity: 0.85; } }
.led-text { color: #fff; font-weight: 700; font-size: 15px; letter-spacing: 2px; }
.status-meta { display: flex; flex-direction: column; gap: 4px; }
.meta-line { color: #fff; font-size: 20px; font-weight: 700; letter-spacing: 1px; }
.meta-line b { background: linear-gradient(120deg, var(--accent-1), var(--accent-2)); -webkit-background-clip: text; background-clip: text; color: transparent; }
.meta-sub { color: var(--text-3); font-size: 11px; }

.hero-stats { display: grid; grid-template-columns: repeat(6, 1fr); gap: 10px; margin-top: 18px; }
.hs-cell { padding: 12px 14px; background: rgba(2,6,23,0.45); border: 1px solid var(--line); border-radius: 10px; }
.hs-label { color: var(--text-3); font-size: 11px; letter-spacing: 2px; margin-bottom: 6px; text-transform: uppercase; }
.hs-val { color: #fff; font-size: 18px; font-weight: 700; letter-spacing: 1px; }
.hs-val b { background: linear-gradient(120deg, var(--accent-1), var(--accent-2)); -webkit-background-clip: text; background-clip: text; color: transparent; }
.hs-val.small { font-size: 14px; }
.hs-unit { color: var(--text-3); font-size: 11px; font-weight: 400; margin-left: 4px; letter-spacing: 1px; }

/* ===== 速率 ===== */
.rate-row { display: flex; align-items: center; gap: 22px; padding: 8px 4px 4px; }
.rate-slider { flex: 1; }
.rate-input { display: flex; align-items: center; gap: 8px; min-width: 180px; }
.rate-input :deep(.el-input-number) { width: 130px; }
.rate-input :deep(.el-input__inner) { background: rgba(2,6,23,0.6) !important; color: #fff !important; border: 1px solid var(--line) !important; }
.rate-input :deep(.el-input-number__decrease, .el-input-number__increase) { background: rgba(56,189,248,0.12); color: var(--accent-1); border-color: var(--line); }
.rate-input :deep(.el-input-number__decrease:hover, .el-input-number__increase:hover) { background: rgba(56,189,248,0.25); }
.rate-unit { color: var(--text-3); font-size: 12px; letter-spacing: 1px; }

.preset-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-top: 14px; }
.preset-label { color: var(--text-3); font-size: 12px; letter-spacing: 1px; }
.chip-btn { background: rgba(2,6,23,0.5) !important; border: 1px solid var(--line) !important; color: var(--text-2) !important; letter-spacing: 1px; }
.chip-btn:hover { color: #fff !important; border-color: var(--accent-1) !important; }
.chip-btn.active { color: #fff !important; background: linear-gradient(135deg, rgba(56,189,248,0.32), rgba(167,139,250,0.18)) !important; border-color: var(--accent-1) !important; box-shadow: 0 0 0 1px var(--accent-1), 0 6px 16px rgba(56,189,248,0.18); }
.chip-icon { margin-right: 4px; }

.apply-row { display: flex; align-items: center; gap: 18px; margin-top: 18px; padding-top: 14px; border-top: 1px dashed var(--line); }
.apply-hint { color: var(--text-3); font-size: 12px; letter-spacing: 1px; }
.apply-hint b { color: var(--accent-1); margin: 0 4px; font-weight: 700; }
.badge { display: inline-block; padding: 1px 8px; background: rgba(56,189,248,0.18); color: var(--accent-1); border-radius: 999px; font-size: 11px; margin-left: 6px; letter-spacing: 1px; }

/* ===== 立即注入 ===== */
.inject-row { display: flex; align-items: flex-end; gap: 22px; flex-wrap: wrap; }
.inject-field { display: flex; flex-direction: column; gap: 6px; }
.inject-field label { color: var(--text-3); font-size: 11px; letter-spacing: 1px; }

/* ===== 危险区 ===== */
.danger-panel { border-color: rgba(239,68,68,0.35); }
.danger-panel::before { background: linear-gradient(180deg, #f87171, #ef4444); }

/* ===== 按钮 ===== */
.primary-btn { background: linear-gradient(135deg, var(--accent-1), var(--accent-2)) !important;
  border: none !important; color: #fff !important; font-weight: 700; letter-spacing: 2px;
  box-shadow: 0 8px 20px rgba(56,189,248,0.18); }
.primary-btn:hover { filter: brightness(1.1); }
.ops-btn { background: rgba(2,6,23,0.55) !important; border: 1px solid var(--line) !important; color: var(--text-2) !important; letter-spacing: 2px; }
.ops-btn:hover { color: #fff !important; border-color: var(--accent-1) !important; background: rgba(56,189,248,0.1) !important; }
.ops-btn.is-active, .ops-btn:focus { color: #fff !important; border-color: var(--accent-1) !important; background: rgba(56,189,248,0.14) !important; }
.ops-btn__icon { margin-right: 4px; }
.danger-btn { background: transparent !important; border: 1px solid rgba(239,68,68,0.45) !important; color: #fca5a5 !important; font-weight: 700; letter-spacing: 2px; }
.danger-btn:hover { background: rgba(239,68,68,0.18) !important; border-color: rgba(239,68,68,0.7) !important; }

/* 大号开关 */
.big-switch { transform: scale(1.15); }

@media (max-width: 1100px) {
  .hero-stats { grid-template-columns: repeat(3, 1fr); }
}

/* ===== 模拟数据分析 ===== */
.analysis-panel { border-color: rgba(167,139,250,0.32); }
.analysis-panel::before { background: linear-gradient(180deg, var(--accent-2), var(--accent-1)); }
.auto-switch { margin-right: 10px; }
.ana-cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; margin-bottom: 16px; }
.ana-card { padding: 12px 14px; background: rgba(2,6,23,0.45); border: 1px solid var(--line); border-radius: 10px; }
.ana-label { color: var(--text-3); font-size: 11px; letter-spacing: 2px; margin-bottom: 6px; }
.ana-val { color: #fff; font-size: 20px; font-weight: 700; letter-spacing: 1px; }
.ana-unit { color: var(--text-3); font-size: 11px; font-weight: 400; margin-left: 3px; }
.ana-sub { color: var(--text-3); font-size: 11px; margin-top: 4px; }
.ana-levels { display: flex; gap: 8px; margin-top: 6px; }
.lv { font-size: 13px; font-weight: 700; padding: 2px 8px; border-radius: 999px; }
.lv-c { color: #fca5a5; background: rgba(239,68,68,0.16); }
.lv-w { color: #fcd34d; background: rgba(245,158,11,0.16); }
.lv-i { color: #7dd3fc; background: rgba(56,189,248,0.16); }
.ana-err { color: #fca5a5; font-size: 12px; margin-bottom: 12px; }

.ana-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-bottom: 14px; }
.ana-box { padding: 14px 16px; background: rgba(2,6,23,0.42); border: 1px solid var(--line); border-radius: 12px; }
.ana-box-title { color: #fff; font-size: 13px; font-weight: 700; letter-spacing: 1px; margin-bottom: 12px; }
.ana-box-title.row { display: flex; align-items: center; }
.ana-empty { color: var(--text-3); font-size: 12px; padding: 14px 0; text-align: center; }

.bar-row { display: flex; align-items: center; gap: 10px; margin-bottom: 9px; }
.bar-label { width: 64px; color: var(--text-2); font-size: 12px; text-align: right; flex: none; }
.bar-track { flex: 1; height: 12px; background: rgba(2,6,23,0.6); border-radius: 999px; overflow: hidden; border: 1px solid var(--line); }
.bar-fill { height: 100%; border-radius: 999px; background: linear-gradient(90deg, var(--accent-1), var(--accent-2)); transition: width .4s ease; }
.bar-num { width: 44px; color: #fff; font-size: 12px; font-weight: 700; flex: none; }

.trend-svg { width: 100%; height: auto; display: block; }
.trend-x { fill: var(--text-3); font-size: 9px; text-anchor: middle; }

.ana-table { width: 100%; border-collapse: collapse; font-size: 12px; }
.ana-table th { color: var(--text-3); text-align: left; font-weight: 600; padding: 8px 10px; border-bottom: 1px solid var(--line); letter-spacing: 1px; }
.ana-table td { color: var(--text-2); padding: 8px 10px; border-bottom: 1px solid rgba(148,163,184,0.08); }
.ana-table tbody tr:hover { background: rgba(56,189,248,0.06); }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 11px; color: var(--accent-1); }
.detail-cell { color: var(--text-3); max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tag { font-size: 11px; font-weight: 700; padding: 2px 9px; border-radius: 999px; }
.tag-on { color: #34d399; background: rgba(52,211,153,0.16); }
.tag-off { color: var(--text-3); background: rgba(148,163,184,0.14); }

/* 暗色分页器 */
.ana-pager { margin-top: 12px; display: flex; justify-content: flex-end; }
.ana-pager :deep(.el-pagination__total),
.ana-pager :deep(.el-pagination__jump) { color: var(--text-3); font-size: 12px; }
.ana-pager :deep(.el-pager li),
.ana-pager :deep(.btn-prev),
.ana-pager :deep(.btn-next) {
  background: rgba(2,6,23,0.6) !important; color: var(--text-2) !important; border: 1px solid var(--line); }
.ana-pager :deep(.el-pager li.is-active) {
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2)) !important; color: #fff !important; border-color: transparent; }
.ana-pager :deep(.el-pager li:hover) { color: #fff !important; }
.ana-pager :deep(.el-pagination .el-select .el-input__inner) {
  background: rgba(2,6,23,0.6) !important; color: #fff !important; }

@media (max-width: 1100px) {
  .ana-cards { grid-template-columns: repeat(2, 1fr); }
  .ana-grid { grid-template-columns: 1fr; }
}
/* ===== 真实业务流量 ===== */
.realtraffic-panel { border-color: rgba(52,211,153,0.32); }
.realtraffic-panel::before { background: linear-gradient(180deg, #34d399, #22d3ee); }
.rt-stats { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; margin-bottom: 14px; }
.rt-cell { padding: 12px 14px; background: rgba(2,6,23,0.45); border: 1px solid var(--line); border-radius: 10px; }
.rt-label { color: var(--text-3); font-size: 11px; letter-spacing: 2px; margin-bottom: 6px; }
.rt-val { color: #fff; font-size: 22px; font-weight: 700; letter-spacing: 1px; }
.rt-val.acc { background: linear-gradient(120deg, #34d399, #22d3ee); -webkit-background-clip: text; background-clip: text; color: transparent; }
.rt-unit { color: var(--text-3); font-size: 11px; font-weight: 400; margin-left: 3px; }
.rt-svg { width: 100%; height: auto; display: block; }
.rt-x { fill: var(--text-3); font-size: 9px; text-anchor: middle; }
@media (max-width: 1100px) { .rt-stats { grid-template-columns: repeat(2, 1fr); } }

</style>
