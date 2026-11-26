<template>
  <div class="dashboard">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">数据看板</div>
          <div class="panel-sub">基于 RocketMQ 实时聚合的运营指标</div>
        </div>
        <div class="head-spacer" />
        <div class="auto" :class="{ 'is-on': auto }">
          <span class="auto__dot" />
          <span class="auto__txt">{{ auto ? '实时' : '已暂停' }}</span>
        </div>
        <el-button class="primary-btn" size="small" :loading="loading" @click="load">刷 新</el-button>
      </div>

      <div class="stat-grid">
        <div class="stat stat--clickable" @click="openDrawer('all', '全部异常事件')">
          <div class="stat-icon" style="background: linear-gradient(135deg, #38bdf8, #818cf8)">📦</div>
          <div>
            <div class="stat-value">{{ board?.totalWaybill ?? '—' }}</div>
            <div class="stat-label">运单总数 · 点击查看 →</div>
          </div>
        </div>
        <div class="stat stat--clickable" @click="openDrawer('all', '全部异常事件')">
          <div class="stat-icon" style="background: linear-gradient(135deg, #f97316, #ef4444)">⚠️</div>
          <div>
            <div class="stat-value">{{ board?.totalException ?? '—' }}</div>
            <div class="stat-label">异常件 · 点击查看明细 →</div>
          </div>
        </div>
        <div class="stat stat--clickable" @click="openDrawer('all', '全部异常事件')">
          <div class="stat-icon" style="background: linear-gradient(135deg, #facc15, #f59e0b)">📈</div>
          <div>
            <div class="stat-value">{{ board?.exceptionRate ?? '—' }}<span class="unit">%</span></div>
            <div class="stat-label">异常率 · 点击查看明细 →</div>
          </div>
        </div>
        <div class="stat stat--clickable" @click="openDrawer('all', '全部异常事件')">
          <div class="stat-icon" style="background: linear-gradient(135deg, #f472b6, #a78bfa)">📞</div>
          <div>
            <div class="stat-value">{{ board?.complaintRate ?? '—' }}<span class="unit">%</span></div>
            <div class="stat-label">客诉率 · 点击查看明细 →</div>
          </div>
        </div>
      </div>
    </div>

    <!-- ─────────── 实时异常监控 ─────────── -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">实时异常监控</div>
          <div class="panel-sub">近 24 小时异常趋势、类型分布、通知流水 · {{ relativeTime }}</div>
        </div>
        <div class="head-spacer" />
        <div class="range">
          <button v-for="r in ranges" :key="r.key"
                  :class="['range__btn', { 'is-active': range === r.key }]"
                  @click="range = r.key; rebuildChart()">
            {{ r.label }}
          </button>
        </div>
        <el-button class="link-btn" text size="small" @click="auto = !auto" style="margin-left: 6px">
          {{ auto ? '⏸ 暂停自动刷新' : '▶ 开启自动刷新' }}
        </el-button>
        <el-button class="ops-btn" size="small" :loading="simulating" @click="triggerSimulate" style="margin-left: 6px">
          ⚡ 模拟异常
        </el-button>
      </div>

      <!-- 等级卡片 -->
      <div class="levels">
        <div class="level level--clickable level--critical" @click="openDrawer('level', '严重等级事件', { level: 'critical' })">
          <div class="level__tag">严重 · 点击查看 →</div>
          <div class="level__num">{{ levelCounts.critical }}</div>
          <div class="level__bar"><span :style="{ width: pct(levelCounts.critical) + '%' }" /></div>
        </div>
        <div class="level level--clickable level--warning" @click="openDrawer('level', '警告等级事件', { level: 'warning' })">
          <div class="level__tag">警告 · 点击查看 →</div>
          <div class="level__num">{{ levelCounts.warning }}</div>
          <div class="level__bar"><span :style="{ width: pct(levelCounts.warning) + '%' }" /></div>
        </div>
        <div class="level level--clickable level--info" @click="openDrawer('level', '一般等级事件', { level: 'info' })">
          <div class="level__tag">一般 · 点击查看 →</div>
          <div class="level__num">{{ levelCounts.info }}</div>
          <div class="level__bar"><span :style="{ width: pct(levelCounts.info) + '%' }" /></div>
        </div>
        <div class="level level--clickable level--total" @click="openDrawer('all', '全部异常事件 (24h)')">
          <div class="level__tag">总计 (24h) · 点击查看 →</div>
          <div class="level__num">{{ totalExceptions }}</div>
          <div class="level__bar"><span :style="{ width: '100%' }" /></div>
        </div>
      </div>

      <!-- 主体两列：左折线 / 右柱状 -->
      <div class="charts">
        <div class="chart chart--line">
          <div class="chart__title">
            <span class="dot dot--blue" />异常趋势（最近 {{ ranges.find(r => r.key === range)?.label }} · 点击数据点查看）
          </div>
          <svg :viewBox="`0 0 ${LW} ${LH}`" class="chart__svg" preserveAspectRatio="none">
            <defs>
              <linearGradient id="lineFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="#38bdf8" stop-opacity="0.45" />
                <stop offset="100%" stop-color="#38bdf8" stop-opacity="0" />
              </linearGradient>
              <linearGradient id="lineStroke" x1="0" y1="0" x2="1" y2="0">
                <stop offset="0%"   stop-color="#38bdf8" />
                <stop offset="100%" stop-color="#a78bfa" />
              </linearGradient>
            </defs>

            <!-- 横向网格 -->
            <g class="grid">
              <line v-for="y in gridY" :key="'gy'+y" :x1="0" :y1="y" :x2="LW" :y2="y" stroke="rgba(56,189,248,0.08)" />
            </g>

            <!-- 路径 -->
            <path v-if="pointsArea.length > 1 && hasTrend" :d="areaPath" fill="url(#lineFill)" :class="{ 'fade-in': chartReady }" />
            <path v-if="pointsPath.length > 1 && hasTrend" :d="linePath" fill="none" stroke="url(#lineStroke)" stroke-width="2"
                  :class="{ 'stroke-draw': chartReady }" />

            <!-- 数据点（可点击） -->
            <g v-if="chartReady && hasTrend">
              <circle v-for="(p, i) in pointsAll" :key="'p'+i" :cx="p.x" :cy="p.y" r="6"
                      fill="rgba(167,139,250,0.001)" stroke="transparent" stroke-width="1.5"
                      class="dot-hot" @click="onPointClick(p)">
                <title>{{ p.label }} → {{ p.value }} 件（点击查看）</title>
              </circle>
              <circle v-for="(p, i) in pointsAll" :key="'pv'+i" :cx="p.x" :cy="p.y" r="3"
                      fill="#a78bfa" stroke="#0f172a" stroke-width="1.5" pointer-events="none" />
            </g>

            <!-- 0 轴线 -->
            <line :x1="0" :y1="LH - 18" :x2="LW" :y2="LH - 18" stroke="rgba(148,163,184,0.18)" />

            <!-- x 轴标签 -->
            <g v-if="chartReady" class="axis-x">
              <text v-for="(p, i) in xLabels" :key="'xl'+i" :x="p.x" :y="LH - 4"
                    text-anchor="middle">{{ p.label }}</text>
            </g>
          </svg>
          <div v-if="chartReady && !hasTrend" class="chart__zero">
            <div class="chart__zero-t">当前时间窗内没有异常事件</div>
            <div class="chart__zero-s">可点右上角「⚡ 模拟异常」生成演示数据</div>
          </div>
          <div v-if="!chartReady" class="chart__loading">
            <div class="spinner" />图表载入中…
          </div>
        </div>

        <div class="chart chart--bar">
          <div class="chart__title">
            <span class="dot dot--violet" />异常类型分布（点击柱查看该类型明细）
          </div>
          <div v-if="byType.length === 0" class="chart__empty">暂无数据</div>
          <div v-else class="bars">
            <div v-for="(b, i) in byType" :key="b.label" class="bar bar--clickable"
                 :style="{ '--delay': i * 80 + 'ms' }"
                 @click="openDrawer('type', b.label + ' 类型事件', { label: b.label })">
              <div class="bar__count mono">{{ b.count }}</div>
              <div class="bar__rail">
                <div class="bar__fill" :style="{ height: b.pct + '%' }"
                     :class="`bar__fill--${typeLevel(b.label)}`" />
              </div>
              <div class="bar__label">{{ b.label }} ›</div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- ─────────── 通知流水 ─────────── -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">异常件主动通知流水（点击查看详情）</div>
          <div class="panel-sub">实时从通知服务拉取 · 与「通知记录」共享数据源</div>
        </div>
        <div class="head-spacer" />
        <el-button class="link-btn" text size="small" @click="load">↻ 重 刷</el-button>
      </div>
      <div v-if="notifLoading" class="notif-empty">
        <div class="spinner" />正在拉取通知流水…
      </div>
      <div v-else-if="notifFeed.length === 0" class="notif-empty">
        <div class="notif-empty__icon">🪶</div>
        <div class="notif-empty__txt">当前时间窗内暂无新通知</div>
      </div>
      <div v-else class="notif-feed">
        <div v-for="(n, i) in notifFeed" :key="(n.id ?? i) + '-' + i" class="notif notif--clickable"
             :class="`notif--${levelOf(n)}`" :style="{ '--delay': i * 60 + 'ms' }"
             @click="openNotifDetail(n)">
          <span class="notif__dot" />
          <div class="notif__body">
            <div class="notif__top">
              <span class="notif__level mono">{{ levelLabel(levelOf(n)) }}</span>
              <span class="notif__type">{{ typeOf(n) }}</span>
              <span class="notif__time mono">{{ formatNotifTime(n.createdAt) }}</span>
            </div>
            <div class="notif__txt">
              <el-tag size="small" type="primary" effect="dark" round style="margin-right:6px">
                {{ n.expressNo || '—' }}
              </el-tag>
              {{ (n.receiverName || '—') }} · {{ n.content || n.detail || '—' }}
            </div>
          </div>
          <span class="notif__arrow">›</span>
        </div>
      </div>
      <el-pagination
        v-if="notifTotal > 0"
        class="notif-pager"
        layout="total, sizes, prev, pager, next, jumper"
        :total="notifTotal"
        :page-size="notifSize"
        :current-page="notifPage"
        :page-sizes="[5, 10, 20, 50]"
        background
        @current-change="onNotifPageChange"
        @size-change="onNotifSizeChange" />
    </div>

    <!-- ═══════════ 明细抽屉 ═══════════ -->
    <el-drawer
      v-model="drawerOpen"
      :title="drawerTitle"
      direction="rtl"
      size="760px"
      :with-header="true"
      :close-on-click-modal="true">
      <!-- head 区域：全部用 inline style 兜底，避免 CSS 类作用域问题 -->
      <div :style="{
        padding: '20px 24px 18px',
        borderBottom: '1px solid rgba(56,189,248,0.2)',
        background: 'linear-gradient(180deg, rgba(15,23,42,0.92), rgba(2,8,23,0.92))',
      }">
        <div :style="{
          display: 'flex', alignItems: 'center', gap: '8px',
          color: '#cbd5e1', fontSize: '13px', letterSpacing: '1px',
          marginBottom: '14px',
        }">
          <span :style="{ fontSize: '16px' }">📊</span>
          <span>{{ drawerSubtitle }}</span>
        </div>
        <div :style="{ display: 'flex', gap: '10px', flexWrap: 'wrap' }">
          <div :style="{
            display: 'inline-flex', alignItems: 'baseline', gap: '6px',
            padding: '8px 16px', borderRadius: '8px',
            background: 'rgba(15,23,42,0.7)',
            border: '1px solid rgba(56,189,248,0.3)',
          }">
            <span :style="{ fontSize: '20px', fontWeight: '700', color: '#fff', fontFamily: 'Cascadia Code, JetBrains Mono, monospace' }">{{ drawerTotal }}</span>
            <span :style="{ fontSize: '12px', color: '#cbd5e1', letterSpacing: '1px' }">条记录</span>
          </div>
          <div v-if="events.length > 0" :style="{
            display: 'inline-flex', alignItems: 'baseline', gap: '6px',
            padding: '8px 16px', borderRadius: '8px',
            background: 'rgba(244,63,94,0.22)',
            border: '1px solid rgba(244,63,94,0.5)',
          }">
            <span :style="{ fontSize: '20px', fontWeight: '700', color: '#fda4af', fontFamily: 'Cascadia Code, JetBrains Mono, monospace' }">{{ countByLevel('critical') }}</span>
            <span :style="{ fontSize: '12px', color: '#fda4af', letterSpacing: '1px' }">严重</span>
          </div>
          <div v-if="events.length > 0" :style="{
            display: 'inline-flex', alignItems: 'baseline', gap: '6px',
            padding: '8px 16px', borderRadius: '8px',
            background: 'rgba(245,158,11,0.22)',
            border: '1px solid rgba(245,158,11,0.5)',
          }">
            <span :style="{ fontSize: '20px', fontWeight: '700', color: '#fcd34d', fontFamily: 'Cascadia Code, JetBrains Mono, monospace' }">{{ countByLevel('warning') }}</span>
            <span :style="{ fontSize: '12px', color: '#fcd34d', letterSpacing: '1px' }">警告</span>
          </div>
          <div v-if="events.length > 0" :style="{
            display: 'inline-flex', alignItems: 'baseline', gap: '6px',
            padding: '8px 16px', borderRadius: '8px',
            background: 'rgba(56,189,248,0.22)',
            border: '1px solid rgba(56,189,248,0.5)',
          }">
            <span :style="{ fontSize: '20px', fontWeight: '700', color: '#7dd3fc', fontFamily: 'Cascadia Code, JetBrains Mono, monospace' }">{{ countByLevel('info') }}</span>
            <span :style="{ fontSize: '12px', color: '#7dd3fc', letterSpacing: '1px' }">一般</span>
          </div>
        </div>
      </div>

      <div v-if="drawerLoading" class="evt-drawer__loading">
        <div class="spinner" />加载中…
      </div>
      <div v-else-if="events.length === 0" class="evt-drawer__empty">
        <div class="evt-drawer__empty-icon">📭</div>
        <div class="evt-drawer__empty-txt">没有匹配的事件</div>
      </div>
      <div v-else :style="{
        background: 'linear-gradient(180deg, #0b1224 0%, #020617 100%)',
        padding: '18px 24px 24px',
        minHeight: '100%',
        display: 'flex',
        flexDirection: 'column',
        gap: '14px',
      }">
        <div v-for="(ev, i) in events" :key="ev.id || i"
             class="evt-card" :class="`evt-card--${ev.level}`"
             :style="{
               background: 'rgba(15,23,42,0.85)',
               padding: '18px 20px 20px',
               borderRadius: '12px',
               border: '1px solid rgba(56,189,248,0.2)',
               position: 'relative',
               boxShadow: '0 4px 18px rgba(2,8,23,0.6)',
               marginBottom: '14px',
               animationDelay: (i * 35) + 'ms',
               display: 'block',
               minHeight: '120px',
             }">
          <!-- head 区：等级 + 类型 + 时间 -->
          <div :style="{
            display: 'flex',
            alignItems: 'center',
            gap: '10px',
            marginBottom: '14px',
            paddingBottom: '12px',
            borderBottom: '1px dashed rgba(148,163,184,0.25)',
          }">
            <span :style="{
              fontSize: '11px',
              letterSpacing: '1.5px',
              padding: '4px 12px',
              borderRadius: '999px',
              fontWeight: '600',
              background: ev.level === 'critical' ? 'rgba(239,68,68,0.22)'
                       : ev.level === 'warning'  ? 'rgba(250,204,21,0.22)'
                       : 'rgba(56,189,248,0.22)',
              color:      ev.level === 'critical' ? '#fda4af'
                       : ev.level === 'warning'  ? '#fcd34d'
                       : '#7dd3fc',
              border:     '1px solid ' + (ev.level === 'critical' ? 'rgba(239,68,68,0.45)'
                                       : ev.level === 'warning'  ? 'rgba(250,204,21,0.45)'
                                       : 'rgba(56,189,248,0.45)'),
            }">{{ levelLabel(ev.level) }}</span>
            <span :style="{ fontSize: '15px', color: '#fff', fontWeight: '600', letterSpacing: '1px' }">
              {{ ev.typeLabel }}
            </span>
            <span :style="{ color: '#94a3b8', fontSize: '12px', marginLeft: 'auto', fontFamily: 'Cascadia Code, JetBrains Mono, monospace' }">
              {{ formatNotifTime(ev.time) }}
            </span>
          </div>

          <!-- body 区：运单 / 订单 / 收件 / 详情（用 inline style 兜底，绝不依赖 CSS 作用域） -->
          <div :style="{ display: 'flex', flexDirection: 'column', gap: '10px', marginTop: '4px' }">
            <!-- 运单号（必有） -->
            <div :style="{ display: 'flex', alignItems: 'center', gap: '12px', padding: '4px 0' }">
              <span :style="{ color: '#cbd5e1', fontSize: '12px', width: '64px', flexShrink: '0', letterSpacing: '1.5px' }">运单号</span>
              <span :style="{ color: '#f8fafc', fontSize: '14px', fontWeight: '500', flex: '1', wordBreak: 'break-all', fontFamily: 'Cascadia Code, JetBrains Mono, monospace', minWidth: '0' }">
                {{ ev.expressNo || '—' }}
              </span>
              <button v-if="ev.expressNo"
                :style="{
                  background: 'transparent', border: '1px solid rgba(56,189,248,0.4)',
                  color: '#7dd3fc', fontSize: '11px', padding: '4px 10px',
                  borderRadius: '5px', cursor: 'pointer', flexShrink: '0',
                }"
                @click.stop="copyText(ev.expressNo, '运单号已复制')">📋 复制</button>
            </div>

            <!-- 订单号 -->
            <div :style="{ display: 'flex', alignItems: 'center', gap: '12px', padding: '4px 0' }">
              <span :style="{ color: '#cbd5e1', fontSize: '12px', width: '64px', flexShrink: '0', letterSpacing: '1.5px' }">订单号</span>
              <span :style="{ color: '#f8fafc', fontSize: '14px', fontWeight: '500', flex: '1', wordBreak: 'break-all', fontFamily: 'Cascadia Code, JetBrains Mono, monospace', minWidth: '0' }">
                {{ ev.orderNo || '—' }}
              </span>
              <button v-if="ev.orderNo"
                :style="{
                  background: 'transparent', border: '1px solid rgba(56,189,248,0.4)',
                  color: '#7dd3fc', fontSize: '11px', padding: '4px 10px',
                  borderRadius: '5px', cursor: 'pointer', flexShrink: '0',
                }"
                @click.stop="copyText(ev.orderNo, '订单号已复制')">📋 复制</button>
            </div>

            <!-- 收件人 -->
            <div :style="{ display: 'flex', alignItems: 'center', gap: '12px', padding: '4px 0' }">
              <span :style="{ color: '#cbd5e1', fontSize: '12px', width: '64px', flexShrink: '0', letterSpacing: '1.5px' }">收件人</span>
              <span :style="{ color: '#f8fafc', fontSize: '14px', fontWeight: '500', flex: '1', wordBreak: 'break-all', minWidth: '0' }">
                {{ ev.userName || '—' }}
              </span>
            </div>

            <!-- 详情（独立突出块） -->
            <div :style="{
              marginTop: '8px',
              padding: '12px 14px',
              background: 'rgba(56,189,248,0.08)',
              borderLeft: '3px solid rgba(56,189,248,0.55)',
              borderRadius: '6px',
            }">
              <div :style="{ color: '#cbd5e1', fontSize: '12px', letterSpacing: '1.5px', marginBottom: '6px' }">详情</div>
              <div :style="{ color: '#f1f5f9', fontSize: '14px', lineHeight: '1.7', wordBreak: 'break-word' }">
                {{ ev.detail || '—' }}
              </div>
            </div>
          </div>

          <!-- id 右下角 -->
          <div :style="{
            position: 'absolute',
            right: '14px',
            bottom: '6px',
            fontSize: '10px',
            color: 'rgba(203,213,225,0.7)',
            letterSpacing: '1px',
            fontFamily: 'Cascadia Code, JetBrains Mono, monospace',
          }">#{{ ev.id || '—' }}</div>
        </div>

        <el-pagination
          v-if="drawerTotal > 0"
          class="evt-pager"
          layout="total, sizes, prev, pager, next, jumper"
          :total="drawerTotal"
          :page-size="drawerSize"
          :current-page="drawerPage"
          :page-sizes="[5, 10, 20, 50]"
          background
          @current-change="onDrawerPageChange"
          @size-change="onDrawerSizeChange" />
      </div>
    </el-drawer>

    <!-- 通知单条详情弹窗（点击通知流水时） -->
    <el-dialog
      v-model="notifDialogOpen"
      title="通知详情"
      width="520px"
      :close-on-click-modal="true">
      <div v-if="notifSelected" class="notif-dialog">
        <div class="kv">
          <div class="k">运单号</div>
          <div class="v mono">{{ notifSelected.expressNo || '—' }}</div>
        </div>
        <div class="kv">
          <div class="k">收件人</div>
          <div class="v">{{ notifSelected.receiverName || '—' }}</div>
        </div>
        <div class="kv">
          <div class="k">类型</div>
          <div class="v">
            <el-tag size="small" :type="notifLevelTagType(notifSelected)" effect="dark" round>
              {{ typeOf(notifSelected) }} · {{ levelLabel(levelOf(notifSelected)) }}
            </el-tag>
          </div>
        </div>
        <div class="kv">
          <div class="k">时间</div>
          <div class="v mono">{{ formatNotifTime(notifSelected.createdAt) }}</div>
        </div>
        <div class="kv">
          <div class="k">内容</div>
          <div class="v evt-content">{{ notifSelected.content || notifSelected.detail || '—' }}</div>
        </div>
      </div>
      <template #footer>
        <el-button class="link-btn" @click="notifDialogOpen = false">关 闭</el-button>
        <el-button class="primary-btn" @click="trackExpress(notifSelected)" :disabled="!notifSelected?.expressNo">
          🚚 查询轨迹
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api'

const board = ref(null)
const loading = ref(false)
const auto = ref(true)
const simulating = ref(false)
let timer = null

const LW = 720, LH = 220

const ranges = [
  { key: '6h',  label: '6 小时',  window: 6  },
  { key: '12h', label: '12 小时', window: 12 },
  { key: '24h', label: '24 小时', window: 24 },
]
const range = ref('24h')
const chartReady = ref(false)

const hourlyRaw = ref([])
const levelCounts = ref({ critical: 0, warning: 0, info: 0 })
const byType = ref([])
const notifFeed = ref([])
const notifLoading = ref(false)
const notifPage = ref(1)
const notifSize = ref(10)
const notifTotal = ref(0)

const totalExceptions = computed(() => {
  const a = levelCounts.value || {}
  return (a.critical || 0) + (a.warning || 0) + (a.info || 0)
})
const relativeTime = computed(() => {
  if (!board.value?.updatedAt) return '尚未加载'
  const dt = Math.round((Date.now() - board.value.updatedAt) / 1000)
  return dt < 5 ? '刚刚' : `${dt}s 前更新`
})

// === 折线图坐标 ===
const series = computed(() => {
  const w = ranges.find(r => r.key === range.value)?.window || 24
  return hourlyRaw.value.slice(-w)
})
const yMax = computed(() => {
  const m = series.value.reduce((a, b) => Math.max(a, b.total || 0), 0)
  return Math.max(m + 1, 4)
})
const gridY = computed(() => {
  const m = yMax.value
  const yA = LH - 18
  return [yA - (LH * 0.25), yA - (LH * 0.5), yA - (LH * 0.75)]
})
const pointsPath = computed(() => series.value.map((row, i) => {
  const x = (i / Math.max(series.value.length - 1, 1)) * LW
  const y = (LH - 18) - ((row.total || 0) / yMax.value) * (LH - 36)
  return [x, y]
}))
const pointsArea = computed(() => pointsPath.value)
const pointsAll = computed(() => pointsPath.value.map((p, i) => ({
  x: p[0], y: p[1],
  value: series.value[i]?.total ?? 0,
  label: series.value[i]?.hour ?? '',
  hourKey: series.value[i]?.hourKey ?? ''
})))
// 当前时间窗内是否真有数据：全为 0 时不画"贴着底边的直线"，改画空态提示
const hasTrend = computed(() => pointsAll.value.some(p => (p.value || 0) > 0))
const linePath = computed(() => polyline(pointsPath.value))
const areaPath = computed(() => {
  if (pointsPath.value.length < 1) return ''
  const baseY = LH - 18
  let d = `M ${pointsPath.value[0][0]} ${baseY} L ${pointsPath.value[0][0]} ${pointsPath.value[0][1]}`
  for (let i = 1; i < pointsPath.value.length; i++) {
    d += ` L ${pointsPath.value[i][0]} ${pointsPath.value[i][1]}`
  }
  d += ` L ${pointsPath.value.at(-1)[0]} ${baseY} Z`
  return d
})
const xLabels = computed(() => {
  const arr = series.value
  if (arr.length === 0) return []
  const idx = [0, Math.floor(arr.length / 2), arr.length - 1]
  return idx.map(i => ({
    x: (i / Math.max(arr.length - 1, 1)) * LW,
    label: arr[i]?.hour?.slice(-5) || ''
  }))
})

function polyline(arr) {
  if (arr.length === 0) return ''
  return 'M ' + arr.map(p => `${p[0]} ${p[1]}`).join(' L ')
}

// === 颜色映射（与 ai-service 异常类型中文对齐） ===
function typeLevel(label) {
  return ({
    '延误':   'warning',
    '破损':   'critical',
    '丢件':   'critical',
    '拒收':   'warning',
    '地址异常': 'info',
    '其他':   'info',
  })[label] || 'info'
}
function pct(v) {
  const max = Math.max(levelCounts.value.critical, levelCounts.value.warning, levelCounts.value.info, 1)
  return Math.round((v || 0) * 100 / max)
}

function levelOf(n) {
  const txt = (n.content || '') + ' ' + (n.detail || '')
  if (/(丢件|破损|损毁)/.test(txt)) return 'critical'
  if (/(延误|拒收|滞留)/.test(txt)) return 'warning'
  return 'info'
}
function typeOf(n) {
  const txt = (n.content || '') + ' ' + (n.detail || '')
  if (/延误/.test(txt)) return '延误'
  if (/破损|损毁/.test(txt)) return '破损'
  if (/丢件/.test(txt)) return '丢件'
  if (/拒收/.test(txt)) return '拒收'
  if (/地址|无法联系/.test(txt)) return '地址异常'
  return '其他'
}
function levelLabel(l) {
  return { critical: '严重', warning: '警告', info: '一般' }[l] || '一般'
}
function notifLevelTagType(n) {
  const l = levelOf(n)
  return { critical: 'danger', warning: 'warning', info: 'info' }[l] || 'info'
}
function formatNotifTime(t) {
  if (!t) return '—'
  const d = new Date(t)
  if (isNaN(d.getTime())) return String(t)
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(d.getMonth()+1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

// 通知流水数据源：优先用 notification-service 分页接口（H2 重启后可能为空），
// 空库时回退到实时缓存快照 recentNotifications（单页展示，保证看板始终有数据）。
async function loadNotifFeed() {
  notifLoading.value = true
  try {
    const r = await adminApi.notifications(notifPage.value, notifSize.value)
    // 拦截器返回完整 {code,message,data}；分页数据在 data 内（Java 包裹）。
    // 用 data ?? r 同时兼容 ai-service 裸返回。
    const payload = r?.data ?? r
    const items = Array.isArray(payload) ? payload : (payload?.items || [])
    const total = Array.isArray(payload) ? items.length : (payload?.total ?? items.length)
    if (items.length === 0 && (board.value?.recentNotifications?.length)) {
      // 通知表为空 → 回退到实时缓存快照（非分页，单页展示）
      const fb = (board.value.recentNotifications || []).map(n => ({
        ...n,
        createdAt: n.createdAt || n.time,
        receiverName: n.receiverName || n.userName,
      }))
      notifFeed.value = fb
      notifTotal.value = fb.length
    } else {
      notifFeed.value = items.map(n => ({
        ...n,
        createdAt: n.createdAt || n.time,
        receiverName: n.receiverName || n.userName,
      }))
      notifTotal.value = total
    }
  } catch (e) {
    notifFeed.value = []
    notifTotal.value = 0
  } finally {
    notifLoading.value = false
  }
}

function onNotifPageChange(p) { notifPage.value = p; loadNotifFeed() }
function onNotifSizeChange(s) { notifSize.value = s; notifPage.value = 1; loadNotifFeed() }

async function load() {
  loading.value = true
  chartReady.value = false
  try {
    // axios 拦截器已 unwrap，后端返回 Result包装 → body.data 才是真正数据
    const r = await adminApi.dashboard()
    const body = r && r.data ? r.data : r
    board.value = body
    hourlyRaw.value = body?.hourly24h || []
    levelCounts.value = body?.levelCounts || { critical: 0, warning: 0, info: 0 }
    byType.value = body?.byType || []
    if (totalExceptions.value === 0 && byType.value.length === 0 && !seeded) {
      seeded = true
      try {
        await adminApi.simulateException()
        const r2 = await adminApi.dashboard()
        const body2 = r2 && r2.data ? r2.data : r2
        board.value = body2
        hourlyRaw.value = body2?.hourly24h || []
        levelCounts.value = body2?.levelCounts || { critical: 0, warning: 0, info: 0 }
        byType.value = body2?.byType || []
      } catch (e) { /* ignore */ }
    }
    await loadNotifFeed()
  } catch (e) {
    hourlyRaw.value = []
    levelCounts.value = { critical: 0, warning: 0, info: 0 }
    byType.value = []
  } finally {
    loading.value = false
    requestAnimationFrame(() => {
      setTimeout(() => { chartReady.value = true }, 50)
    })
  }
}

let seeded = false

async function triggerSimulate() {
  simulating.value = true
  try {
    await adminApi.simulateException()
    ElMessage.success('已注入异常事件')
    await load()
  } catch (e) {
    ElMessage.error('模拟失败：' + (e.response?.data?.message || e.message))
  } finally {
    simulating.value = false
  }
}

function rebuildChart() {
  chartReady.value = false
  requestAnimationFrame(() => {
    setTimeout(() => { chartReady.value = true }, 30)
  })
}

// ════════════════════════════════════════
// 明细抽屉
// ════════════════════════════════════════
const drawerOpen = ref(false)
const drawerTitle = ref('异常事件明细')
const drawerSubtitle = ref('')
const drawerLoading = ref(false)
const events = ref([])
const drawerMode = ref('all')   // all | hour | type | level
const drawerFilter = ref({})   // {hourKey?} {label?} {level?}
const drawerPage = ref(1)
const drawerSize = ref(10)
const drawerTotal = ref(0)

async function openDrawer(mode, title, filter = {}) {
  drawerMode.value = mode
  drawerTitle.value = title
  drawerFilter.value = filter
  drawerSubtitle.value = title
  drawerPage.value = 1
  drawerOpen.value = true
  await loadDrawer()
}

async function loadDrawer() {
  drawerLoading.value = true
  events.value = []
  try {
    let resp
    if (drawerMode.value === 'hour') {
      resp = await adminApi.exceptionByHourPage(drawerFilter.value.hourKey, drawerPage.value, drawerSize.value)
    } else if (drawerMode.value === 'type') {
      resp = await adminApi.exceptionByTypePage(drawerFilter.value.label, drawerPage.value, drawerSize.value)
    } else if (drawerMode.value === 'level') {
      resp = await adminApi.exceptionByLevelPage(drawerFilter.value.level, drawerPage.value, drawerSize.value)
    } else {
      resp = await adminApi.exceptionRecentPage(drawerPage.value, drawerSize.value)
    }
    // 分页接口返回 { total, page, size, items }。拦截器返回完整 {code,message,data}，
    // 分页数据在 data 内（Java 包裹）；用 data ?? resp 同时兼容 ai-service 裸返回。
    const payload = resp?.data ?? resp
    const items = Array.isArray(payload) ? payload : (payload?.items || [])
    events.value = items
    drawerTotal.value = Array.isArray(payload) ? items.length : (payload?.total ?? items.length)
  } catch (e) {
    events.value = []
    drawerTotal.value = 0
    ElMessage.error('加载明细失败：' + (e.response?.data?.message || e.message))
  } finally {
    drawerLoading.value = false
  }
}

function onDrawerPageChange(p) { drawerPage.value = p; loadDrawer() }
function onDrawerSizeChange(s) { drawerSize.value = s; drawerPage.value = 1; loadDrawer() }

function countByLevel(lv) {
  return events.value.filter(e => (e.level || '').toLowerCase() === lv).length
}

function onPointClick(p) {
  if (!p.hourKey) {
    ElMessage.warning('该小时无 hourKey，无法查看')
    return
  }
  openDrawer('hour', `${p.label} 异常事件明细`, { hourKey: p.hourKey })
}

// ════════════════════════════════════════
// 通知流水点击 → 弹窗
// ════════════════════════════════════════
const notifDialogOpen = ref(false)
const notifSelected = ref(null)
function openNotifDetail(n) {
  notifSelected.value = n
  notifDialogOpen.value = true
}
async function trackExpress(n) {
  if (!n?.expressNo) return
  try {
    const r = await adminApi.expressTrack(n.expressNo)
    const body = r && r.data ? r.data : r
    const txt = Array.isArray(body) ? body.map(x => `· ${x.time || ''} ${x.context || x.desc || ''}`).join('\n')
                                       : (body?.context || body?.desc || '暂无轨迹')
    ElMessageBox.alert(txt, `${n.expressNo} 物流轨迹`, { confirmButtonText: '知道了' })
  } catch (e) {
    ElMessage.error('查询轨迹失败：' + (e.response?.data?.message || e.message))
  }
}

// ════════════════════════════════════════
// 复制
// ════════════════════════════════════════
async function copyText(t, msg) {
  if (!t) return
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(String(t))
    } else {
      const ta = document.createElement('textarea')
      ta.value = String(t); ta.style.position = 'fixed'; ta.style.opacity = '0'
      document.body.appendChild(ta); ta.select()
      document.execCommand('copy'); document.body.removeChild(ta)
    }
    ElMessage.success(msg || '已复制')
  } catch (e) {
    ElMessage.error('复制失败：' + e.message)
  }
}

onMounted(() => {
  load()
  timer = setInterval(() => { if (auto.value) load() }, 30000)
})
onBeforeUnmount(() => { if (timer) clearInterval(timer) })

watch(auto, (on) => {
  if (timer) { clearInterval(timer); timer = null }
  if (on) timer = setInterval(() => load(), 30000)
})

let tick = setInterval(() => { board.value && board.value.updatedAt && (board.value = { ...board.value }) }, 1000)
onBeforeUnmount(() => clearInterval(tick))
</script>

<style scoped>
.dashboard { display: flex; flex-direction: column; gap: 16px; padding: 4px; }

/* —— 顶部 4 统计卡 —— */
.stat-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; }
@media (max-width: 980px) { .stat-grid { grid-template-columns: repeat(2, 1fr); } }
.stat { display: flex; align-items: center; gap: 14px; padding: 18px; background: linear-gradient(135deg, rgba(56,189,248,0.08), rgba(167,139,250,0.04)); border: 1px solid rgba(56,189,248,0.12); border-radius: 12px; position: relative; overflow: hidden; transition: all .25s ease; }
.stat::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px; background: linear-gradient(180deg, var(--accent-1), var(--accent-2)); }
.stat--clickable { cursor: pointer; }
.stat--clickable:hover { transform: translateY(-2px); border-color: rgba(56,189,248,0.4); box-shadow: 0 8px 24px rgba(56,189,248,0.18); }
.stat--clickable:active { transform: translateY(0); }
.stat-icon { width: 48px; height: 48px; border-radius: 12px; display: grid; place-items: center; font-size: 22px; box-shadow: 0 8px 24px rgba(2,8,23,0.35); }
.stat-value { font-size: 26px; color: #fff; font-weight: 700; letter-spacing: 1px; }
.stat-value .unit { font-size: 14px; color: var(--text-2); margin-left: 2px; }
.stat-label { color: var(--text-3); font-size: 12px; letter-spacing: 2px; margin-top: 4px; }

/* —— 自动刷新状态徽标 —— */
.auto {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 4px 10px; border-radius: 999px; font-size: 11px;
  border: 1px solid rgba(56,189,248,0.2); color: var(--text-3);
  letter-spacing: 2px; margin-right: 8px;
}
.auto__dot { width: 7px; height: 7px; border-radius: 50%; background: #64748b; box-shadow: 0 0 0 0 rgba(0,0,0,0); }
.auto.is-on .auto__dot { background: #34d399; animation: autoBeat 1.6s ease-out infinite; }
.auto.is-on { color: #34d399; border-color: rgba(52,211,153,0.35); }
@keyframes autoBeat {
  0%   { box-shadow: 0 0 0 0    rgba(52,211,153,0.55); }
  60%  { box-shadow: 0 0 0 8px  rgba(52,211,153,0); }
  100% { box-shadow: 0 0 0 0    rgba(52,211,153,0); }
}

/* —— 时间范围 segmented —— */
.range { display: inline-flex; padding: 3px; border-radius: 10px; background: rgba(15,23,42,0.6); border: 1px solid rgba(56,189,248,0.18); }
.range__btn { font-size: 12px; letter-spacing: 1px; color: var(--text-3); background: transparent; border: none; padding: 5px 12px; border-radius: 7px; cursor: pointer; transition: all .2s ease; }
.range__btn:hover { color: #fff; }
.range__btn.is-active { color: #fff; background: linear-gradient(120deg, #38bdf8, #a78bfa); box-shadow: 0 4px 12px rgba(56,189,248,0.3); }

/* —— 等级卡片 —— */
.levels { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin-bottom: 16px; }
@media (max-width: 760px) { .levels { grid-template-columns: repeat(2, 1fr); } }
.level { padding: 12px 14px; border-radius: 10px; background: rgba(15,23,42,0.5); border: 1px solid rgba(56,189,248,0.12); position: relative; overflow: hidden; transition: all .25s ease; }
.level--clickable { cursor: pointer; }
.level--clickable:hover { transform: translateY(-2px); border-color: rgba(56,189,248,0.4); box-shadow: 0 8px 24px rgba(56,189,248,0.18); }
.level--clickable:active { transform: translateY(0); }
.level__tag { font-size: 11px; color: var(--text-3); letter-spacing: 2px; text-transform: uppercase; }
.level__num { font-size: 26px; font-weight: 700; color: #fff; line-height: 1.1; margin: 6px 0 10px; }
.level__bar { height: 6px; border-radius: 3px; background: rgba(148,163,184,0.12); overflow: hidden; }
.level__bar span { display: block; height: 100%; border-radius: 3px; transition: width 1.1s cubic-bezier(.4,.0,.2,1); }
.level--critical .level__bar span { background: linear-gradient(90deg, #f43f5e, #ef4444); box-shadow: 0 0 8px rgba(244,63,94,0.55); }
.level--warning  .level__bar span { background: linear-gradient(90deg, #f59e0b, #facc15); box-shadow: 0 0 8px rgba(245,158,11,0.55); }
.level--info     .level__bar span { background: linear-gradient(90deg, #38bdf8, #818cf8); box-shadow: 0 0 8px rgba(56,189,248,0.55); }
.level--total    .level__bar span { background: linear-gradient(90deg, #34d399, #a78bfa); }

/* —— 主体两列 —— */
.charts { display: grid; grid-template-columns: 1.6fr 1fr; gap: 14px; }
@media (max-width: 1100px) { .charts { grid-template-columns: 1fr; } }

.chart { padding: 12px 14px; border-radius: 10px;
  background: linear-gradient(135deg, rgba(56,189,248,0.04), rgba(167,139,250,0.02));
  border: 1px solid rgba(56,189,248,0.12);
}
.chart__title {
  display: flex; align-items: center; gap: 8px;
  font-size: 13px; color: var(--text-2); letter-spacing: 1px;
  margin-bottom: 10px;
}
.chart__title .dot { width: 8px; height: 8px; border-radius: 50%; display: inline-block; }
.dot--blue   { background: #38bdf8; box-shadow: 0 0 0 3px rgba(56,189,248,0.18); }
.dot--violet { background: #a78bfa; box-shadow: 0 0 0 3px rgba(167,139,250,0.18); }

.chart__svg { width: 100%; height: 220px; display: block; }
.chart__loading, .chart__empty {
  padding: 60px 0; text-align: center; color: var(--text-2); font-size: 12px;
}
.spinner {
  display: inline-block; width: 14px; height: 14px;
  border: 2px solid rgba(56,189,248,0.3); border-top-color: #38bdf8;
  border-radius: 50%; animation: spin .8s linear infinite;
  margin-right: 6px; vertical-align: middle;
}
@keyframes spin { to { transform: rotate(360deg); } }

.axis-x { fill: rgba(148,163,184,0.55); font-size: 9px; }

.fade-in { animation: fadeIn .8s ease-out; }
@keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }
.stroke-draw { stroke-dasharray: 1800; stroke-dashoffset: 1800; animation: stroke 1.4s ease-out forwards; }
@keyframes stroke { to { stroke-dashoffset: 0; } }

/* —— 折线图可点击数据点 —— */
.dot-hot { cursor: pointer; transition: all .15s ease; }
.dot-hot:hover { fill: rgba(167,139,250,0.35) !important; stroke: #a78bfa !important; stroke-width: 2 !important; }

/* —— 柱状图 —— */
.bars { display: flex; align-items: flex-end; gap: 10px; padding: 14px 6px 4px; height: 200px; border-bottom: 1px solid rgba(148,163,184,0.18); border-left: 1px solid rgba(148,163,184,0.18); }
.bar { flex: 1; min-width: 0; display: flex; flex-direction: column; align-items: center; justify-content: flex-end; position: relative; opacity: 0; animation: barIn .6s ease-out forwards; animation-delay: var(--delay); }
.bar--clickable { cursor: pointer; transition: all .2s ease; border-radius: 6px; padding: 4px 2px; margin: 0 -2px; }
.bar--clickable:hover { background: rgba(56,189,248,0.08); transform: translateY(-2px); }
.bar--clickable:active { transform: translateY(0); }
@keyframes barIn { from { opacity: 0; transform: translateY(12px); } to { opacity: 1; transform: translateY(0); } }
.bar__count { color: #fff; font-size: 12px; font-weight: 600; margin-bottom: 4px; }
.bar__rail { width: 70%; height: 150px; background: rgba(15,23,42,0.5); border-radius: 6px 6px 0 0; display: flex; align-items: flex-end; overflow: hidden; }
.bar__fill { width: 100%; border-radius: 6px 6px 0 0; transition: height 1.1s cubic-bezier(.4,.0,.2,1); background: linear-gradient(180deg, #38bdf8, #818cf8); }
.bar__fill--critical { background: linear-gradient(180deg, #f43f5e, #ef4444); }
.bar__fill--warning  { background: linear-gradient(180deg, #f59e0b, #facc15); }
.bar__fill--info     { background: linear-gradient(180deg, #38bdf8, #818cf8); }
.bar__label { margin-top: 6px; font-size: 11px; color: var(--text-3); letter-spacing: 1px; }
.bar--clickable:hover .bar__label { color: #fff; }

/* —— 通知流水 —— */
.notif-empty { padding: 30px 0; text-align: center; color: var(--text-3); }
.notif-empty__icon { font-size: 30px; opacity: 0.6; margin-bottom: 6px; }
.notif-empty__txt { font-size: 12px; letter-spacing: 2px; }

.notif-feed { display: flex; flex-direction: column; gap: 10px; }
.notif { display: flex; gap: 10px; padding: 10px 14px; background: rgba(15,23,42,0.55); border: 1px solid rgba(56,189,248,0.1); border-radius: 9px; position: relative; overflow: hidden; opacity: 0; animation: notifIn .5s ease-out forwards; animation-delay: var(--delay); transition: all .2s ease; }
.notif--clickable { cursor: pointer; }
.notif--clickable:hover { background: rgba(15,23,42,0.8); border-color: rgba(56,189,248,0.4); transform: translateX(2px); }
@keyframes notifIn { from { opacity: 0; transform: translateX(-8px); } to { opacity: 1; transform: translateX(0); } }
.notif::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px; }
.notif--critical::before { background: linear-gradient(180deg, #f43f5e, #ef4444); }
.notif--warning::before  { background: linear-gradient(180deg, #f59e0b, #facc15); }
.notif--info::before     { background: linear-gradient(180deg, #38bdf8, #818cf8); }
.notif__dot { flex: 0 0 8px; width: 8px; height: 8px; border-radius: 50%; margin-top: 6px; background: rgba(148,163,184,0.5); }
.notif--critical .notif__dot { background: #ef4444; box-shadow: 0 0 0 3px rgba(239,68,68,0.18); }
.notif--warning  .notif__dot { background: #facc15; box-shadow: 0 0 0 3px rgba(250,204,21,0.18); }
.notif--info     .notif__dot { background: #38bdf8; box-shadow: 0 0 0 3px rgba(56,189,248,0.18); }
.notif__body { flex: 1; min-width: 0; }
.notif__top { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.notif__level { font-size: 10px; letter-spacing: 1.5px; padding: 2px 8px; border-radius: 999px; }
.notif--critical .notif__level { background: rgba(239,68,68,0.18);   color: #fda4af; }
.notif--warning  .notif__level { background: rgba(250,204,21,0.18);  color: #fcd34d; }
.notif--info     .notif__level { background: rgba(56,189,248,0.18);  color: #7dd3fc; }
.notif__type { font-size: 12px; color: #fff; font-weight: 600; letter-spacing: 1px; }
.notif__time { color: var(--text-3); font-size: 11px; margin-left: auto; }
.notif__txt { font-size: 13px; color: var(--text-2); line-height: 1.6; word-break: break-word; }
.notif__arrow { align-self: center; color: var(--text-3); font-size: 20px; transition: transform .2s ease; }
.notif--clickable:hover .notif__arrow { color: #38bdf8; transform: translateX(4px); }

.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }
</style>

<style>
/* ═══════ 明细抽屉：全局命中 .el-drawer（无需 custom-class，覆盖 overlay/container/panel/body/header） ═══════ */
/* 强制深色：背景 / 面板 / header / body 全部覆盖 element-plus 默认白底 */
.el-drawer__container,
.el-drawer__wrapper,
.evt-drawer,
.evt-drawer .el-drawer__panel,
.evt-drawer .el-drawer__header,
.evt-drawer .el-drawer__body,
.el-drawer__panel,
.el-drawer__header,
.el-drawer__body {
  background-color: #020617 !important;
}
.evt-drawer .el-drawer__panel,
.el-drawer__panel {
  background: linear-gradient(180deg, #0b1224 0%, #020617 100%) !important;
  border-left: 1px solid rgba(56,189,248,0.25) !important;
  box-shadow: -8px 0 32px rgba(0,0,0,0.6) !important;
}
.evt-drawer .el-drawer__header,
.el-drawer__header {
  padding: 18px 24px !important;
  margin: 0 !important;
  background: linear-gradient(180deg, #0f172a 0%, #020617 100%) !important;
  border-bottom: 1px solid rgba(56,189,248,0.3) !important;
  color: #f1f5f9 !important;
  font-size: 16px !important;
  font-weight: 600 !important;
  letter-spacing: 1.5px !important;
}
.evt-drawer .el-drawer__title,
.el-drawer__title { color: #f1f5f9 !important; }
.evt-drawer .el-drawer__close,
.el-drawer__close { color: rgba(255,255,255,0.75) !important; font-size: 22px !important; }
.evt-drawer .el-drawer__close:hover,
.el-drawer__close:hover { color: #fff !important; }
.evt-drawer .el-drawer__body,
.el-drawer__body { padding: 0 !important; }

/* head section */
.evt-drawer__head {
  padding: 18px 24px 16px;
  border-bottom: 1px solid rgba(56,189,248,0.18);
  background: rgba(15,23,42,0.6);
}
.evt-drawer__crumb {
  display: flex; align-items: center; gap: 8px;
  color: #cbd5e1;
  font-size: 13px;
  letter-spacing: 1px;
  margin-bottom: 14px;
}
.evt-drawer__crumb .crumb-icon { font-size: 16px; }
.evt-drawer__stats { display: flex; gap: 10px; flex-wrap: wrap; }
.stat-chip {
  display: inline-flex; align-items: baseline; gap: 6px;
  padding: 8px 16px;
  border-radius: 8px;
  background: rgba(15,23,42,0.7);
  border: 1px solid rgba(56,189,248,0.25);
}
.stat-chip--accent { background: rgba(244,63,94,0.18); border-color: rgba(244,63,94,0.4); }
.stat-chip--warn   { background: rgba(245,158,11,0.18); border-color: rgba(245,158,11,0.4); }
.stat-chip--info   { background: rgba(56,189,248,0.18); border-color: rgba(56,189,248,0.4); }
.stat-chip__num { font-size: 20px; font-weight: 700; color: #fff; font-family: "Cascadia Code", "JetBrains Mono", monospace; }
.stat-chip__lbl { font-size: 12px; color: #cbd5e1; letter-spacing: 1px; }
.stat-chip--accent .stat-chip__num { color: #fda4af; }
.stat-chip--warn   .stat-chip__num { color: #fcd34d; }
.stat-chip--info   .stat-chip__num { color: #7dd3fc; }

/* 加载/空态 */
.evt-drawer__loading, .evt-drawer__empty { padding: 80px 0; text-align: center; color: #94a3b8; font-size: 14px; }
.evt-drawer__empty-icon { font-size: 44px; opacity: 0.6; margin-bottom: 10px; }
.evt-drawer__empty-txt { font-size: 13px; letter-spacing: 2px; }

/* 列表容器 */
.evt-list {
  padding: 20px 24px 28px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: calc(100vh - 200px);
  overflow-y: auto;
}
.evt-list::-webkit-scrollbar { width: 8px; }
.evt-list::-webkit-scrollbar-track { background: rgba(15,23,42,0.3); }
.evt-list::-webkit-scrollbar-thumb { background: rgba(56,189,248,0.4); border-radius: 4px; }

/* 单卡片 —— 宽裕、信息分层、清晰对比 */
.evt-card {
  padding: 18px 20px 20px;
  background: rgba(15,23,42,0.85);
  border: 1px solid rgba(56,189,248,0.2);
  border-radius: 12px;
  position: relative;
  overflow: hidden;
  opacity: 0;
  animation: evtIn .4s ease-out forwards;
  animation-delay: var(--delay);
  transition: all .2s ease;
}
.evt-card:hover {
  background: rgba(15,23,42,0.95);
  border-color: rgba(56,189,248,0.45);
  transform: translateY(-2px);
  box-shadow: 0 8px 24px rgba(56,189,248,0.15);
}
.evt-card::before {
  content: '';
  position: absolute;
  left: 0; top: 0; bottom: 0;
  width: 4px;
}
.evt-card--critical::before { background: linear-gradient(180deg, #f43f5e, #ef4444); }
.evt-card--warning::before  { background: linear-gradient(180deg, #f59e0b, #facc15); }
.evt-card--info::before     { background: linear-gradient(180deg, #38bdf8, #818cf8); }
@keyframes evtIn { from { opacity: 0; transform: translateY(8px); } to { opacity: 1; transform: translateY(0); } }

.evt-card__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
  padding-bottom: 12px;
  border-bottom: 1px dashed rgba(148,163,184,0.2);
}
.evt-card__level {
  font-size: 11px;
  letter-spacing: 1.5px;
  padding: 4px 12px;
  border-radius: 999px;
  font-weight: 600;
}
.lvl--critical { background: rgba(239,68,68,0.22);  color: #fda4af; border: 1px solid rgba(239,68,68,0.4); }
.lvl--warning  { background: rgba(250,204,21,0.22); color: #fcd34d; border: 1px solid rgba(250,204,21,0.4); }
.lvl--info     { background: rgba(56,189,248,0.22); color: #7dd3fc; border: 1px solid rgba(56,189,248,0.4); }
.evt-card__type { font-size: 15px; color: #fff; font-weight: 600; letter-spacing: 1px; }
.evt-card__time { color: #94a3b8; font-size: 12px; margin-left: auto; }

/* body：信息分层 */
.evt-card__body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.evt-card__line {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 2px 0;
}
.evt-card__label {
  color: #94a3b8;
  font-size: 12px;
  letter-spacing: 1.5px;
  width: 64px;
  flex-shrink: 0;
}
.evt-card__value {
  color: #f1f5f9;
  font-size: 14px;
  font-weight: 500;
  flex: 1;
  word-break: break-all;
  min-width: 0;
}

/* 详情突出块 */
.evt-card__detail {
  margin-top: 6px;
  padding: 12px 14px;
  background: rgba(56,189,248,0.06);
  border-left: 3px solid rgba(56,189,248,0.5);
  border-radius: 6px;
}
.evt-card__detail .evt-card__label { margin-bottom: 6px; }
.evt-card__detail-text {
  color: #e2e8f0;
  font-size: 14px;
  line-height: 1.7;
  word-break: break-word;
}

.evt-card__copy {
  background: transparent;
  border: 1px solid rgba(56,189,248,0.35);
  color: #7dd3fc;
  font-size: 11px;
  padding: 4px 10px;
  border-radius: 5px;
  cursor: pointer;
  transition: all .15s ease;
  flex-shrink: 0;
}
.evt-card__copy:hover { background: rgba(56,189,248,0.18); border-color: #38bdf8; color: #fff; }

.evt-card__id {
  position: absolute;
  right: 14px;
  bottom: 6px;
  font-size: 10px;
  color: rgba(148,163,184,0.5);
  letter-spacing: 1px;
}

/* ═══════ 通知详情弹窗 ═══════ */
.notif-dialog { display: flex; flex-direction: column; gap: 12px; }
.notif-dialog .kv { display: flex; gap: 12px; align-items: flex-start; padding-bottom: 8px; border-bottom: 1px dashed rgba(148,163,184,0.15); }
.notif-dialog .kv:last-child { border-bottom: none; }
.notif-dialog .k { color: var(--text-3); font-size: 12px; width: 60px; letter-spacing: 1px; }
.notif-dialog .v { color: var(--text); font-size: 13px; flex: 1; }
.notif-dialog .evt-content { white-space: pre-wrap; line-height: 1.6; padding: 8px 10px; background: rgba(56,189,248,0.05); border-radius: 6px; }

/* ═══════ 分页器（通知流水 + 明细抽屉） ═══════ */
.notif-pager,
.evt-pager {
  display: flex;
  justify-content: center;
  margin-top: 14px;
  padding: 10px 0 2px;
}
.evt-pager {
  margin-top: 8px;
  padding: 12px 24px 16px;
}
.notif-pager .el-pagination,
.evt-pager .el-pagination {
  --el-pagination-bg-color: rgba(8,12,28,0.6);
  --el-pagination-text-color: #cbd5e1;
  --el-pagination-button-color: #cbd5e1;
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: #64748b;
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: #38bdf8;
}
.notif-pager .el-pagination .el-pager li.is-active,
.evt-pager .el-pagination .el-pager li.is-active {
  background: linear-gradient(90deg, #38bdf8, #a78bfa);
  color: #fff; font-weight: 700;
  border-radius: 6px;
}
.notif-pager .el-pagination .el-pager li,
.evt-pager .el-pagination .el-pager li {
  background: rgba(56,189,248,0.08);
  color: #cbd5e1;
  border-radius: 6px;
}
.notif-pager .el-pagination .btn-prev,
.notif-pager .el-pagination .btn-next,
.evt-pager .el-pagination .btn-prev,
.evt-pager .el-pagination .btn-next {
  background: rgba(56,189,248,0.08);
  border-radius: 6px;
}
.notif-pager .el-pagination .el-pagination__total,
.notif-pager .el-pagination .el-pagination__jump,
.evt-pager .el-pagination .el-pagination__total,
.evt-pager .el-pagination .el-pagination__jump {
  color: #94a3b8;
}

/* 折线图空态：全 0 时不画贴底直线，改为居中的说明，避免看起来像渲染坏了 */
.chart--line { position: relative; }
.chart__zero {
  position: absolute; inset: 34px 0 26px; display: grid; place-content: center;
  text-align: center; gap: 7px; pointer-events: none;
  background: radial-gradient(220px 90px at 50% 50%, rgba(56,189,248,0.06), transparent 70%);
}
.chart__zero-t {
  font-size: 13.5px; letter-spacing: 2px; color: #9fb2d8;
}
.chart__zero-s {
  font-size: 11px; letter-spacing: 1.2px; color: #5f6f8e;
}
</style>
