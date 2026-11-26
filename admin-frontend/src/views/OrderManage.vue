<template>
  <div class="orders">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">订单管理</div>
          <div class="panel-sub">全部用户订单（仅 ADMIN 可见），支持按状态筛选与字段编辑</div>
        </div>
        <div class="head-spacer" />
        <el-select v-model="statusFilter" placeholder="全部状态" clearable size="small"
                   style="width: 160px" @change="onStatusChange">
          <el-option label="全部状态" value="" />
          <el-option label="已创建" value="CREATED" />
          <el-option label="已建运单" value="WAYBILL_CREATED" />
          <el-option label="待补单" value="WAYBILL_PENDING" />
          <el-option label="已支付" value="PAID" />
          <el-option label="已完成（已支付 / 已建运单）" value="COMPLETED" />
          <el-option label="已取消" value="CANCELLED" />
        </el-select>
        <el-button class="primary-btn" size="small" :loading="loading" @click="load" style="margin-left: 8px">刷 新</el-button>
      </div>

      <div v-show="loading" class="list-loading">
        <div class="list-loading__box"><div class="spinner" />数据加载中…</div>
      </div>

      <el-empty v-show="!loading && rows.length === 0" :description="total === 0 ? '暂无订单' : '本页没有匹配的订单'" />

      <div v-show="!loading && rows.length > 0" class="order-list">
        <div v-for="o in rows" :key="o.id" class="order-card" :class="{ 'is-loading': openingId === o.id }"
             @click="openDetail(o)">
          <div class="oc-head">
            <div class="oc-no mono">{{ o.orderNo }}</div>
            <div class="oc-head__tags">
              <el-tag v-if="o.urgent" size="small" effect="dark" type="danger" class="urgent-tag">加急</el-tag>
              <el-tag size="small" effect="dark" :type="statusType(o.status)" round>{{ statusLabel(o.status) }}</el-tag>
            </div>
          </div>
          <div class="oc-body">
            <div class="oc-col">
              <div class="oc-label">收件人</div>
              <div class="oc-val">{{ o.receiverName }} · {{ maskPhone(o.receiverPhone) }}</div>
              <div class="oc-addr">订单 ID #{{ o.id }}</div>
            </div>
            <div class="oc-col">
              <div class="oc-label">物品 / 重量</div>
              <div class="oc-val">{{ o.goodsDesc || '—' }} · {{ o.weight || 1 }} kg</div>
              <div class="oc-addr">预估运费 ¥{{ o.fee }}</div>
            </div>
            <div class="oc-col oc-col--right">
              <div class="oc-label">运单号</div>
              <div class="oc-val mono">{{ o.expressNo || '待生成' }}</div>
              <div class="oc-addr">{{ formatTime(o.createdAt) }}</div>
            </div>
          </div>
          <div class="oc-foot">
            <span class="hint remark" v-if="o.remark">📝 {{ o.remark }}</span>
            <span class="hint" v-if="o.updatedAt && o.updatedAt !== o.createdAt">已编辑 · {{ formatTime(o.updatedAt) }}</span>
            <span class="hint" v-if="!o.remark && !(o.updatedAt && o.updatedAt !== o.createdAt)">点击卡片查看详情 / 编辑 →</span>
            <span class="oc-arrow" aria-hidden="true">›</span>
          </div>
        </div>
      </div>

      <!-- 分页器 -->
      <div v-show="!loading && total > 0" class="order-pager">
        <el-pagination
          background
          layout="total, sizes, prev, pager, next, jumper"
          :total="total"
          :page-size="size"
          :current-page="page"
          :page-sizes="[10, 20, 50, 100]"
          @current-change="onPageChange"
          @size-change="onSizeChange"
        />
      </div>
    </div>

    <!-- 订单详情与编辑抽屉（沿用 NotificationView 同款 dark-drawer） -->
    <el-drawer v-model="drawer" :size="520" direction="rtl" class="dark-drawer"
                :with-header="false">
      <div v-if="detail" class="d-content">
        <div class="d-head">
          <div class="d-title">📋 订单详情 <el-tag v-if="detail.urgent" size="small" effect="dark" type="danger" class="urgent-tag">加急件</el-tag></div>
          <div class="d-sub mono">{{ detail.orderNo }}</div>
        </div>

        <!-- ─── 只读字段 ─── -->
        <div class="d-block">
          <div class="d-block__label">基础信息</div>
          <div class="kv"><div class="kv__k">订单号</div><div class="kv__v mono">{{ detail.orderNo }}</div></div>
          <div class="kv"><div class="kv__k">订单 ID</div><div class="kv__v mono">#{{ detail.id }}</div></div>
          <div class="kv"><div class="kv__k">用户 ID</div><div class="kv__v mono">{{ detail.userId }}</div></div>
          <div class="kv"><div class="kv__k">创建时间</div><div class="kv__v mono">{{ formatTime(detail.createdAt) }}</div></div>
          <div class="kv"><div class="kv__k">最后修改</div><div class="kv__v mono">{{ formatTime(detail.updatedAt) }}</div></div>
          <div class="kv"><div class="kv__k">是否加急</div><div class="kv__v"><el-tag v-if="detail.urgent" size="small" effect="dark" type="danger">加急件</el-tag><span v-else>—</span></div></div>
          <div class="kv"><div class="kv__k">下单备注</div><div class="kv__v">{{ detail.remark || '—' }}</div></div>
        </div>

        <div class="d-block">
          <div class="d-block__label">收件信息</div>
          <div class="kv"><div class="kv__k">收件人</div><div class="kv__v">{{ detail.receiverName }}</div></div>
          <div class="kv"><div class="kv__k">联系电话</div><div class="kv__v mono">{{ detail.receiverPhone || '—' }}</div></div>
          <div class="kv"><div class="kv__k">发件人</div><div class="kv__v">{{ detail.senderName }} · {{ maskPhone(detail.senderPhone) }}</div></div>
        </div>

        <div class="d-block">
          <div class="d-block__label">商品 / 物流</div>
          <div class="kv"><div class="kv__k">物品</div><div class="kv__v">{{ detail.goodsDesc || '—' }}</div></div>
          <div class="kv"><div class="kv__k">重量</div><div class="kv__v mono">{{ detail.weight }} kg</div></div>
          <div class="kv"><div class="kv__k">预估运费</div><div class="kv__v mono">¥{{ detail.fee }}</div></div>
          <div class="kv">
            <div class="kv__k">运单号</div>
            <div class="kv__v kv__v--row mono">
              {{ detail.expressNo || '待生成' }}
              <el-button v-if="detail.expressNo" class="link-btn" text size="small" @click="copyText(detail.expressNo, '运单号')">
                📋 复制
              </el-button>
              <el-button v-if="detail.expressNo" class="link-btn" text size="small" @click="loadTrack">
                🚚 {{ trackLoading ? '查询中…' : '查询轨迹' }}
              </el-button>
            </div>
          </div>
        </div>

        <!-- 物流时间线 -->
        <div v-if="track.length > 0" class="d-block">
          <div class="d-block__label">🚚 物流轨迹</div>
          <div class="timeline">
            <div v-for="(t, i) in track" :key="i" class="tl-item" :class="`tl-item--${t.status || 'info'}`">
              <span class="tl-dot" />
              <div class="tl-body">
                <div class="tl-time mono">{{ t.time || '' }}</div>
                <div class="tl-desc">{{ t.desc || t.content || '' }}</div>
              </div>
            </div>
          </div>
        </div>

        <!-- ─── 可编辑字段 ─── -->
        <div class="d-block d-block--edit">
          <div class="d-block__label">⚙️ 可编辑字段</div>

          <div class="form-row">
            <div class="form-label">订单状态</div>
            <el-select v-model="form.status" size="small" class="form-input" :disabled="saving">
              <el-option label="已创建"      value="CREATED" />
              <el-option label="已支付"      value="PAID" />
              <el-option label="已生成运单"  value="WAYBILL_CREATED" />
              <el-option label="运单待生成"  value="WAYBILL_PENDING" />
              <el-option label="已取消"      value="CANCELLED" />
            </el-select>
          </div>

          <div class="form-row">
            <div class="form-label">收货地址</div>
            <el-input v-model="form.receiverAddr" type="textarea" :rows="2" size="small"
                      class="form-input" :disabled="saving" placeholder="完整收货地址" />
          </div>

          <div class="form-row">
            <div class="form-label">管理备注</div>
            <el-input v-model="form.note" type="textarea" :rows="3" size="small"
                      class="form-input" :disabled="saving" placeholder="仅管理员可见的备注" />
          </div>

          <div class="form-actions">
            <el-button class="link-btn" text size="small" :disabled="saving" @click="discard">取 消</el-button>
            <el-button class="primary-btn--alt" size="small" :loading="saving" @click="save">保 存</el-button>
          </div>
        </div>
      </div>
      <div v-else class="d-loading">
        <div class="spinner" />加载中…
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'

const all = ref([])
const rows = ref([])
const loading = ref(true)
const statusFilter = ref('')
const page = ref(1)
const size = ref(10)
const total = ref(0)

const drawer = ref(false)
const detail = ref(null)
const saving = ref(false)
const openingId = ref(null)
const track = ref([])
const trackLoading = ref(false)
const form = reactive({ status: '', receiverAddr: '', note: '' })

async function load() {
  loading.value = true
  try {
    const r = await adminApi.adminOrders(page.value, size.value, statusFilter.value || null)
    all.value = r.data?.items || []
    total.value = r.data?.total ?? all.value.length
    applyFilter()
  } catch (e) {
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function onStatusChange() {
  page.value = 1
  load()
}

function onPageChange(p) {
  page.value = p
  load()
}

function onSizeChange(s) {
  size.value = s
  page.value = 1
  load()
}

function applyFilter() {
  const f = statusFilter.value
  if (!f) { rows.value = all.value; return }
  // 「已完成」是聚合状态：已支付 或 已建运单 都视为完成（服务端已处理，这里兜底）
  if (f === 'COMPLETED') {
    rows.value = all.value.filter(o => o.status === 'PAID' || o.status === 'WAYBILL_CREATED')
    return
  }
  rows.value = all.value.filter(o => o.status === f)
}

function statusType(s) {
  if (s === 'WAYBILL_CREATED') return 'success'
  if (s === 'WAYBILL_PENDING') return 'warning'
  if (s === 'PAID') return 'success'
  if (s === 'CANCELLED') return 'danger'
  return 'info'
}
function statusLabel(s) {
  return { CREATED: '已创建', PAID: '已支付', WAYBILL_CREATED: '已生成运单', WAYBILL_PENDING: '运单待生成', CANCELLED: '已取消' }[s] || s
}
function maskPhone(p) {
  if (!p) return '—'
  return String(p).replace(/(\d{3})\d{4}(\d{4})/, '$1****$2')
}
function formatTime(t) {
  if (!t) return '—'
  try {
    const d = new Date(t)
    if (isNaN(d.getTime())) return String(t)
    const pad = (n) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
  } catch { return String(t) }
}

async function openDetail(o) {
  openingId.value = o.id
  drawer.value = true
  detail.value = null
  track.value = []
  // 先用列表数据兜底显示，再请求详情补全（用户感受瞬时）
  detail.value = { ...o }
  form.status = o.status || 'CREATED'
  form.receiverAddr = o.receiverAddr || ''
  form.note = o.note || ''
  ElMessage({
    message: `正在打开订单 #${o.id}…`,
    type: 'info',
    duration: 1200,
  })
  try {
    const r = await adminApi.adminOrderDetail(o.id)
    detail.value = r.data
    form.status = r.data.status || 'CREATED'
    form.receiverAddr = r.data.receiverAddr || ''
    form.note = r.data.note || ''
    ElMessage.success(`已加载订单 #${o.id} 详情`)
  } catch (e) {
    ElMessage.warning('详情加载失败，已使用列表数据')
  } finally {
    setTimeout(() => { openingId.value = null }, 350)
  }
}

async function loadTrack() {
  if (!detail.value?.expressNo) return
  trackLoading.value = true
  try {
    const r = await adminApi.expressTrack(detail.value.expressNo)
    // 后端 express-service 返回的 trace 结构兼容：[{ time, content }]
    const list = (r && (r.data || r)) || []
    track.value = (Array.isArray(list) ? list : []).map(t => ({
      time: t.time || t.AcceptTime || '',
      desc: t.desc || t.context || t.AcceptStation || t.content || '',
      status: t.status || 'info',
    }))
    if (track.value.length === 0) {
      ElMessage.info('该运单暂无轨迹数据')
    } else {
      ElMessage.success(`已加载 ${track.value.length} 条轨迹`)
    }
  } catch (e) {
    ElMessage.error('轨迹查询失败：' + (e.response?.data?.message || e.message))
  } finally {
    trackLoading.value = false
  }
}

async function copyText(text, label) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`${label}已复制：${text}`)
  } catch (e) {
    // 兼容非安全上下文
    const ta = document.createElement('textarea')
    ta.value = text
    document.body.appendChild(ta)
    ta.select()
    try { document.execCommand('copy'); ElMessage.success(`${label}已复制`) }
    catch { ElMessage.error('复制失败') }
    document.body.removeChild(ta)
  }
}

function discard() {
  if (!detail.value) return
  form.status = detail.value.status || 'CREATED'
  form.receiverAddr = detail.value.receiverAddr || ''
  form.note = detail.value.note || ''
  ElMessage.info('已恢复为原值')
}

async function save() {
  if (!detail.value) return
  saving.value = true
  try {
    const payload = {
      status: form.status,
      receiverAddr: form.receiverAddr,
      note: form.note,
    }
    const r = await adminApi.adminOrderUpdate(detail.value.id, payload)
    detail.value = r.data
    // 同步卡片列表
    const idx = all.value.findIndex(o => o.id === detail.value.id)
    if (idx >= 0) {
      all.value[idx] = { ...all.value[idx], ...detail.value }
      applyFilter()
    }
    ElMessage.success(`订单 #${detail.value.id} 已保存`)
  } catch (e) {
    ElMessage.error('保存失败：' + (e.response?.data?.message || e.message))
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.orders { padding: 4px; }
.order-list { display: flex; flex-direction: column; gap: 14px; }
.order-card {
  padding: 16px 18px;
  background: rgba(8,12,28,0.5);
  border: 1px solid rgba(56,189,248,0.1);
  border-radius: 12px;
  position: relative; overflow: hidden;
  cursor: pointer;
  transition: border-color .2s, transform .2s, box-shadow .25s;
}
.order-card:hover {
  border-color: rgba(56,189,248,0.35);
  transform: translateY(-2px);
  box-shadow: 0 8px 28px rgba(56,189,248,0.18);
}
.order-card:active { transform: translateY(0) scale(0.995); }
.order-card::before {
  content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px;
  background: linear-gradient(180deg, var(--accent-1), var(--accent-2));
}
.oc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.oc-head__tags { display: inline-flex; align-items: center; gap: 6px; }
.urgent-tag { animation: urgentPulse 1.2s ease-in-out infinite; }
@keyframes urgentPulse {
  0%, 100% { box-shadow: 0 0 0 0 rgba(244,63,94,0.55); }
  50% { box-shadow: 0 0 0 4px rgba(244,63,94,0); }
}
.hint.remark { color: #fda4af; max-width: 70%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.oc-no { color: #fff; font-weight: 600; letter-spacing: 1px; font-size: 15px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }
.oc-body { display: grid; grid-template-columns: 1.4fr 1fr 1fr; gap: 16px; }
@media (max-width: 760px) { .oc-body { grid-template-columns: 1fr; } }
.oc-col--right { text-align: right; }
.oc-label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 4px; text-transform: uppercase; }
.oc-val { color: #fff; font-size: 14px; font-weight: 500; }
.oc-addr { color: var(--text-3); font-size: 12px; margin-top: 3px; word-break: break-all; }
.oc-foot {
  margin-top: 12px; padding-top: 10px;
  border-top: 1px dashed rgba(56,189,248,0.12);
  display: flex; justify-content: flex-end;
}
.hint { color: var(--text-3); font-size: 12px; }
.oc-arrow {
  margin-left: 6px; font-size: 18px; color: var(--text-3);
  transition: transform .25s, color .25s;
}
.order-card:hover .oc-arrow { transform: translateX(4px); color: var(--accent-1); }
.order-card.is-loading::after {
  content: ''; position: absolute; inset: 0;
  background: linear-gradient(120deg, transparent 30%, rgba(56,189,248,0.12) 50%, transparent 70%);
  background-size: 200% 100%; animation: ocShine 0.9s linear infinite;
  pointer-events: none;
}
@keyframes ocShine { from { background-position: 200% 0; } to { background-position: -200% 0; } }

/* —— 抽屉（深色） —— */
:deep(.el-drawer) { background: rgba(8,12,28,0.96) !important; }
:deep(.el-drawer__body) { padding: 0; }

.d-content { padding: 18px 22px; color: var(--text); }
.d-head { margin-bottom: 16px; padding-bottom: 14px; border-bottom: 1px dashed rgba(56,189,248,0.15); }
.d-title { font-size: 17px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.d-sub { margin-top: 4px; font-size: 12px; color: var(--text-3); }

.d-block { margin-bottom: 14px; padding: 12px 14px; border-radius: 10px; background: rgba(15,23,42,0.6); border: 1px solid rgba(56,189,248,0.12); }
.d-block__label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 10px; text-transform: uppercase; }
.d-block--edit { background: rgba(56,189,248,0.04); border-color: rgba(56,189,248,0.22); }

.kv { display: flex; align-items: center; justify-content: space-between; padding: 8px 0; border-bottom: 1px dashed rgba(56,189,248,0.08); }
.kv:last-child { border-bottom: none; }
.kv__k { font-size: 11px; color: var(--text-3); letter-spacing: 2px; text-transform: uppercase; flex: 0 0 100px; }
.kv__v { color: var(--text); font-size: 13px; max-width: 60%; text-align: right; word-break: break-all; }
.kv__v--row { display: inline-flex; align-items: center; gap: 8px; }
.kv__v.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

/* —— 物流时间线 —— */
.timeline { display: flex; flex-direction: column; gap: 8px; padding-left: 4px; position: relative; }
.timeline::before {
  content: ''; position: absolute; left: 5px; top: 4px; bottom: 4px;
  width: 1px; background: linear-gradient(180deg, rgba(56,189,248,0.3), rgba(167,139,250,0.2));
}
.tl-item { display: flex; gap: 12px; align-items: flex-start; position: relative; }
.tl-dot {
  width: 11px; height: 11px; border-radius: 50%;
  background: #38bdf8; margin-top: 5px; flex: 0 0 11px;
  box-shadow: 0 0 0 3px rgba(56,189,248,0.18);
}
.tl-item--critical .tl-dot { background: #f43f5e; box-shadow: 0 0 0 3px rgba(244,63,94,0.18); }
.tl-item--warning  .tl-dot { background: #facc15; box-shadow: 0 0 0 3px rgba(250,204,21,0.18); }
.tl-item--success  .tl-dot { background: #34d399; box-shadow: 0 0 0 3px rgba(52,211,153,0.18); }
.tl-body { flex: 1; min-width: 0; }
.tl-time { font-size: 11px; color: var(--text-3); margin-bottom: 2px; }
.tl-desc { font-size: 13px; color: var(--text); line-height: 1.55; word-break: break-word; }

.form-row { display: flex; align-items: flex-start; gap: 12px; margin-bottom: 12px; }
.form-label { flex: 0 0 80px; font-size: 12px; color: var(--text-3); letter-spacing: 1px; padding-top: 6px; }
.form-input { flex: 1; }

.form-actions { display: flex; justify-content: flex-end; gap: 12px; margin-top: 14px; padding-top: 12px; border-top: 1px dashed rgba(56,189,248,0.12); }

/* —— 给 form 内的 primary-btn 用 alt 渐变 —— */
.primary-btn--alt {
  background: linear-gradient(120deg, #f59e0b, #a78bfa) !important;
  border: 1px solid rgba(245,158,11,0.5) !important;
  color: #fff !important;
  font-weight: 600; letter-spacing: 2px;
  padding: 6px 18px; border-radius: 8px !important;
  box-shadow: 0 4px 14px rgba(245,158,11,0.25);
  transition: transform .15s ease, box-shadow .25s ease, filter .25s ease, letter-spacing .25s ease;
}
.primary-btn--alt:hover {
  filter: brightness(1.08);
  box-shadow: 0 8px 24px rgba(167,139,250,0.4);
  letter-spacing: 3px;
}
.primary-btn--alt:active {
  transform: scale(0.94);
  box-shadow: 0 2px 6px rgba(245,158,11,0.3) inset;
  filter: brightness(0.92);
}

.d-loading { padding: 40px 0; text-align: center; color: var(--text-2); }
.spinner {
  display: inline-block; width: 18px; height: 18px;
  border: 2px solid rgba(56,189,248,0.3); border-top-color: #38bdf8;
  border-radius: 50%; animation: spin .8s linear infinite;
  margin-right: 8px; vertical-align: middle;
}
@keyframes spin { to { transform: rotate(360deg); } }

.link-btn { color: var(--accent-1) !important; font-weight: 600; letter-spacing: 1px; }

/* 列表加载占位 */
.list-loading { display: flex; align-items: center; justify-content: center; padding: 50px 0; }
.list-loading__box { display: inline-flex; align-items: center; gap: 10px; color: var(--text-2); font-size: 14px; }

/* 分页器 */
.order-pager { display: flex; justify-content: center; margin-top: 18px; }
.order-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(8,12,28,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.order-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; border-radius: 6px;
}
.order-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08); color: var(--text-2); border-radius: 6px;
}
.order-pager :deep(.el-pagination .btn-prev),
.order-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08); border-radius: 6px;
}
.order-pager :deep(.el-pagination .el-pagination__total),
.order-pager :deep(.el-pagination .el-pagination__jump) { color: var(--text-3); }

</style>
