<template>
  <div class="track">
    <div class="panel track-panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">快递轨迹查询</div>
          <div class="panel-sub">支持顺丰 / 中通 / 圆通 / 韵达 / 京东 等多承运商</div>
        </div>
        <div class="head-spacer" />
      </div>

      <div class="query-row">
        <el-input v-model="no" placeholder="输入运单号，如 SF1234567890" size="large"
                  @keyup.enter="query" />
        <el-button class="primary-btn" size="large" :loading="loading" @click="query">
          <span v-if="!loading" class="ops-btn__icon">⌕</span>
          {{ loading ? '查询中…' : '查 询' }}
        </el-button>
      </div>

      <template v-if="trace">
        <div class="meta-card">
          <div class="meta-item">
            <div class="meta-label">运单号</div>
            <div class="meta-value mono">{{ trace.expressNo }}</div>
          </div>
          <div class="meta-item">
            <div class="meta-label">承运商</div>
            <div class="meta-value carrier">
              <span class="logo" :style="{ background: carrier.color }">{{ carrier.text }}</span>
              <span class="carrier-name">{{ trace.company }}</span>
            </div>
          </div>
          <div class="meta-item">
            <div class="meta-label">当前状态</div>
            <div class="meta-value">
              <el-tag :type="trace.status === '已签收' ? 'success' : 'warning'" effect="dark" round>
                {{ trace.status }}
              </el-tag>
            </div>
          </div>
          <div class="meta-item">
            <div class="meta-label">预计送达</div>
            <div class="meta-value">{{ trace.eta || '—' }}</div>
          </div>
        </div>

        <!-- 包裹信息：收件人 / 商品 / 重量 / 关联订单 / 下单时间 -->
        <div v-if="wb" class="detail-card">
          <div class="detail-grid">
            <div class="kv">
              <div class="kv-k">收件人</div>
              <div class="kv-v">{{ wb.receiverName || '—' }}<span v-if="wb.receiverPhone" class="kv-sub">{{ wb.receiverPhone }}</span></div>
            </div>
            <div class="kv">
              <div class="kv-k">收货地址</div>
              <div class="kv-v">{{ wb.receiverAddr || '—' }}</div>
            </div>
            <div class="kv">
              <div class="kv-k">商品</div>
              <div class="kv-v">{{ wb.goodsDesc || '—' }}</div>
            </div>
            <div class="kv">
              <div class="kv-k">重量</div>
              <div class="kv-v">{{ wb.weight != null ? wb.weight + ' kg' : '—' }}</div>
            </div>
            <div class="kv">
              <div class="kv-k">关联订单</div>
              <div class="kv-v mono">{{ wb.orderNo || '—' }}</div>
            </div>
            <div class="kv">
              <div class="kv-k">下单时间</div>
              <div class="kv-v mono">{{ fmtTime(wb.createdAt) }}</div>
            </div>
          </div>
        </div>

        <!-- 进度条：按状态推进 -->
        <div class="progress-card">
          <div class="progress-track">
            <div class="progress-fill" :style="{ width: progressPct + '%' }" />
            <div v-for="(s, i) in stages" :key="s" class="stage-dot" :class="{ done: i <= stageIdx, cur: i === stageIdx }">
              <span class="stage-label">{{ s }}</span>
            </div>
          </div>
          <div class="progress-hint">
            <span class="hint-icon">{{ stageIdx >= stages.length - 1 ? '✅' : '🚚' }}</span>
            {{ progressHint }}
          </div>
        </div>

        <div class="timeline-card">
          <div class="timeline-title">轨迹详情 <span class="tl-count">共 {{ traceCount }} 条</span></div>
          <el-timeline v-if="traceCount > 0" class="tl">
            <el-timeline-item
              v-for="(n, i) in orderedTraces"
              :key="i"
              :timestamp="n.time"
              :type="i === 0 ? 'primary' : ''"
              :hollow="i !== 0">
              {{ n.desc }}
            </el-timeline-item>
          </el-timeline>
          <el-empty v-else description="暂无轨迹明细，包裹可能刚下单还未揽收" :image-size="70" />
        </div>
      </template>
      <el-empty v-else description="暂无轨迹，请在上面输入运单号查询" />
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const no = ref('')
const trace = ref(null)
const wb = ref(null)          // 运单详情（收件人/商品/重量/下单时间）
const loading = ref(false)

/** Java 后端统一 {code,message,data}，axios 拦截器已把整个 body 返回 → 这里取 data */
function unwrap(r) {
  if (!r) return null
  if (typeof r === 'object' && r.data && typeof r.data === 'object') return r.data
  return Array.isArray(r) ? r : (r.data ?? r)
}

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 19)
}

// 承运商 logo（首字母色块 + 配色）
const CARRIERS = {
  '顺丰': { text: '顺', color: 'linear-gradient(135deg,#000,#333)' },
  '中通': { text: '中', color: 'linear-gradient(135deg,#0ea5e9,#2563eb)' },
  '圆通': { text: '圆', color: 'linear-gradient(135deg,#f59e0b,#d97706)' },
  '韵达': { text: '韵', color: 'linear-gradient(135deg,#10b981,#059669)' },
  '京东': { text: '京', color: 'linear-gradient(135deg,#e11d48,#be123c)' },
  '申通': { text: '申', color: 'linear-gradient(135deg,#8b5cf6,#6d28d9)' },
  '邮政': { text: '邮', color: 'linear-gradient(135deg,#0d9488,#0f766e)' },
  'EMS':  { text: 'E',  color: 'linear-gradient(135deg,#0d9488,#0f766e)' },
}
const carrier = ref({ text: '?', color: 'linear-gradient(135deg,#64748b,#475569)' })
function updateCarrier(name) {
  carrier.value = CARRIERS[name] || { text: (name || '?').charAt(0), color: 'linear-gradient(135deg,#64748b,#475569)' }
}

// 进度阶段（按状态关键词推进）
const stages = ['已揽收', '运输中', '派送中', '已签收']
const stageIdx = ref(0)
const progressPct = ref(0)
const progressHint = ref('')
function updateProgress(status) {
  const s = (status || '')
  let idx = 0
  if (s.includes('运输') || s.includes('中转') || s.includes('发车') || s.includes('到达')) idx = 1
  if (s.includes('揽收') || s.includes('已下单') || s.includes('待揽收')) idx = 0
  if (s.includes('派送') || s.includes('派件') || s.includes('派发')) idx = 2
  if (s.includes('签收')) idx = 3
  if (s.includes('异常') || s.includes('退回')) idx = 1 // 异常回退到运输阶段高亮
  stageIdx.value = idx
  progressPct.value = Math.round(((idx + 1) / stages.length) * 100)
  progressHint.value = s.includes('异常')
    ? '包裹出现异常情况，已为您加急处理，建议转人工客服跟进'
    : (idx >= stages.length - 1 ? '包裹已签收，感谢您的使用～' : '包裹正在运输途中，请耐心等待送达')
}

// 轨迹明细：后端已按「最新 → 最旧」返回，直接展示；此处兜底再排一次序
const orderedTraces = computed(() => {
  const arr = Array.isArray(trace.value?.traces) ? trace.value.traces.slice() : []
  return arr.sort((a, b) => String(b.time || '').localeCompare(String(a.time || '')))
})
const traceCount = computed(() => orderedTraces.value.length)

// 支持从「我的订单」页点击「查看物流轨迹」带单号跳过来
const prefill = localStorage.getItem('prefill_track')
if (prefill) {
  no.value = prefill
  localStorage.removeItem('prefill_track')
}

async function query() {
  const expressNo = no.value.trim()
  if (!expressNo) return ElMessage.warning('请输入运单号')
  loading.value = true
  try {
    const r = await api.track(expressNo)
    const d = unwrap(r)
    if (!d || !d.expressNo) throw new Error('未查询到该运单')
    trace.value = d
    if (d.company) updateCarrier(d.company)
    updateProgress(d.status || '')
    if (traceCount.value === 0) {
      ElMessage.warning('未查询到该单号的轨迹明细')
    }
    // 附带拉运单详情用于补全包裹信息（失败不阻断主流程）
    api.waybillDetail(expressNo)
      .then(x => { wb.value = unwrap(x) })
      .catch(() => { wb.value = null })
  } catch (e) {
    trace.value = null
    wb.value = null
    ElMessage.error('查询失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  // 若由「我的订单」带单号跳过来，自动查询
  if (no.value) query()
})
</script>

<style scoped>
.track { padding: 4px; }
.panel {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
}

.panel-head { display: flex; align-items: center; margin-bottom: 18px; }
.panel-title { color: #fff; font-size: 16px; font-weight: 600; letter-spacing: 1px; }
.panel-sub   { color: var(--text-3); font-size: 12px; margin-top: 2px; }
.head-spacer { flex: 1; }

.query-row { display: flex; gap: 10px; margin-bottom: 18px; max-width: 560px; }

.meta-card {
  display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px;
  margin-bottom: 18px;
  padding: 18px;
  background: rgba(8,12,28,0.55);
  border: 1px solid rgba(56,189,248,0.12);
  border-radius: 12px;
}
@media (max-width: 720px) { .meta-card { grid-template-columns: repeat(2, 1fr); } }

.meta-item { padding: 0 6px; }
.meta-label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 6px; text-transform: uppercase; }
.meta-value { color: #fff; font-size: 15px; font-weight: 500; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }
.carrier { display: flex; align-items: center; gap: 8px; }
.carrier .logo {
  width: 26px; height: 26px; border-radius: 7px;
  display: grid; place-items: center; color: #fff; font-size: 13px; font-weight: 700;
  box-shadow: 0 2px 8px rgba(0,0,0,0.3);
}
.carrier-name { font-size: 14px; font-weight: 500; }

/* 包裹信息卡片 */
.detail-card {
  margin-bottom: 18px;
  padding: 16px 18px;
  background: rgba(8,12,28,0.55);
  border: 1px solid rgba(56,189,248,0.12);
  border-radius: 12px;
}
.detail-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px 18px;
}
@media (max-width: 900px) { .detail-grid { grid-template-columns: repeat(2, 1fr); } }
@media (max-width: 560px) { .detail-grid { grid-template-columns: 1fr; } }
.kv-k { font-size: 11px; color: var(--text-3); letter-spacing: 1px; margin-bottom: 4px; }
.kv-v { color: #e2e8f0; font-size: 13.5px; line-height: 1.6; word-break: break-all; }
.kv-sub { color: var(--text-3); font-size: 12px; margin-left: 8px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

/* 进度条 */
.progress-card {
  margin-bottom: 18px; padding: 18px;
  background: rgba(8,12,28,0.55);
  border: 1px solid rgba(56,189,248,0.12);
  border-radius: 12px;
}
.progress-track {
  position: relative; height: 4px; margin: 18px 10px 28px;
  background: rgba(255,255,255,0.1); border-radius: 999px;
}
.progress-fill {
  position: absolute; left: 0; top: 0; bottom: 0;
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  border-radius: 999px; transition: width .5s ease;
}
.stage-dot {
  position: absolute; top: 50%; transform: translate(-50%, -50%);
  width: 14px; height: 14px; border-radius: 50%;
  background: rgba(255,255,255,0.25);
  border: 2px solid rgba(8,12,28,0.9);
  transition: background .3s ease, box-shadow .3s ease;
}
.stage-dot:nth-child(2) { left: 0%; }
.stage-dot:nth-child(3) { left: 33.33%; }
.stage-dot:nth-child(4) { left: 66.66%; }
.stage-dot:nth-child(5) { left: 100%; }
.stage-dot.done { background: var(--accent-1); }
.stage-dot.cur { background: var(--accent-2); box-shadow: 0 0 0 4px rgba(167,139,250,0.3); }
.stage-label {
  position: absolute; top: 18px; left: 50%; transform: translateX(-50%);
  font-size: 11px; color: var(--text-3); white-space: nowrap;
}
.stage-dot.cur .stage-label { color: var(--accent-2); }
.stage-dot.done .stage-label { color: var(--text-2); }
.progress-hint {
  margin-top: 8px; padding: 10px 14px; border-radius: 10px;
  background: rgba(56,189,248,0.06); color: var(--text-2); font-size: 13px;
  border: 1px solid rgba(56,189,248,0.1);
}
.progress-hint .hint-icon { margin-right: 6px; }

.timeline-card {
  padding: 18px 18px 18px 8px;
  background: rgba(8,12,28,0.55);
  border: 1px solid rgba(56,189,248,0.12);
  border-radius: 12px;
}
.timeline-title {
  color: #fff; font-weight: 600; letter-spacing: 1px;
  margin-bottom: 12px; padding-left: 14px;
}
.tl-count {
  color: var(--text-3); font-size: 12px; font-weight: 400;
  letter-spacing: 0; margin-left: 8px;
}
.tl { padding-left: 6px; }

/* 调整时间轴样式以适配深色 */
.tl :deep(.el-timeline-item__node) {
  background-color: var(--accent-1);
  box-shadow: 0 0 0 4px rgba(56,189,248,0.2);
}
.tl :deep(.el-timeline-item__timestamp) { color: var(--text-3); }
.tl :deep(.el-timeline-item__content) { color: #e2e8f0; }
</style>
