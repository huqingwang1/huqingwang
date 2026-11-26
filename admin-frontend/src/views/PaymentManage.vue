<template>
  <div class="payments">
    <!-- 支付流水 -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">支付流水</div>
          <div class="panel-sub">全部支付记录（payment-service），含状态与交易号</div>
        </div>
        <div class="head-spacer" />
        <el-input v-model="search" size="small" placeholder="搜索订单号 / 运单号" clearable
                  style="width: 200px" @input="applyFilter" />
        <el-button class="primary-btn" size="small" :loading="loading" @click="load" style="margin-left: 8px">刷 新</el-button>
      </div>

      <div v-show="loading" class="list-loading">
        <div class="list-loading__box"><div class="spinner" />数据加载中…</div>
      </div>

      <el-empty v-show="!loading && rows.length === 0"
                :description="search ? '本页无匹配记录' : (total === 0 ? '暂无支付流水 — 用户端支付后会在此展示' : '本页暂无数据')" />

      <div v-show="!loading && rows.length > 0" class="pay-list">
        <div v-for="p in rows" :key="p.id" class="pay-card" :class="{ 'is-refunding': p.status === 'REFUNDING' }">
          <div class="pay-head">
            <div class="pay-order mono">{{ p.orderNo }}</div>
            <el-tag size="small" effect="dark" :type="statusType(p.status)" round>{{ statusLabel(p.status) }}</el-tag>
            <div class="head-spacer" />
            <!-- 待审核：管理员同意/驳回 -->
            <template v-if="p.status === 'REFUNDING'">
              <el-button class="audit-ok-btn" size="small"
                         :loading="auditing === p.orderNo" @click="doAudit(p, true)">同意退款</el-button>
              <el-button class="audit-no-btn" size="small"
                         :loading="auditing === p.orderNo" @click="doAudit(p, false)">驳回</el-button>
            </template>
            <el-button v-else-if="p.status === 'PAID'" class="refund-inline-btn" size="small"
                       :loading="rowRefunding === p.orderNo" @click="rowRefund(p)">退款</el-button>
          </div>

          <!-- 用户提交的退款申请详情 -->
          <div v-if="p.status === 'REFUNDING' && p.refundReason" class="apply-box">
            <div class="ab-title">📋 用户退款申请</div>
            <div class="ab-row"><span class="ab-l">退款理由</span><span class="ab-v">{{ p.refundReason }}</span></div>
            <div class="ab-row">
              <span class="ab-l">申请时间</span>
              <span class="ab-v">{{ formatTime(p.refundAppliedAt) }}</span>
            </div>
            <div class="ab-row">
              <span class="ab-l">运单状态</span>
              <span class="ab-v">
                <el-tag size="small" :type="isDelivered(p.waybillStatusAtApply) ? 'danger' : 'info'" effect="dark">
                  {{ waybillStatusCn(p.waybillStatusAtApply) }}
                </el-tag>
                <span v-if="isDelivered(p.waybillStatusAtApply)" class="ab-tip">已送达，请核实是否已收到货</span>
              </span>
            </div>
          </div>
          <!-- 已审核过：留档处理结果 -->
          <div v-else-if="p.refundHandler && p.status !== 'PENDING'" class="apply-box apply-box--done">
            <div class="ab-title">
              处理结果：{{ p.status === 'REFUNDED' ? '✔ 已退款' : '✘ 已驳回' }}
            </div>
            <div class="ab-row"><span class="ab-l">处理人</span><span class="ab-v">{{ p.refundHandler }}</span></div>
            <div class="ab-row"><span class="ab-l">处理时间</span><span class="ab-v">{{ formatTime(p.refundHandledAt) }}</span></div>
            <div v-if="p.refundRemark" class="ab-row"><span class="ab-l">备注</span><span class="ab-v">{{ p.refundRemark }}</span></div>
          </div>

          <div class="pay-body">
            <div class="pay-col">
              <div class="pay-label">金额</div>
              <div class="pay-amount">¥{{ p.amount }}</div>
              <div class="pay-addr">通道 {{ p.channel || '—' }}</div>
            </div>
            <div class="pay-col">
              <div class="pay-label">运单号</div>
              <div class="pay-val mono">{{ p.expressNo || '—' }}</div>
              <div class="pay-addr">交易号 {{ p.tradeNo || '—' }}</div>
            </div>
            <div class="pay-col pay-col--right">
              <div class="pay-label">时间</div>
              <div class="pay-val">{{ formatTime(p.paidAt || p.createdAt) }}</div>
              <div class="pay-addr">创建 {{ formatTime(p.createdAt) }}</div>
            </div>
          </div>
        </div>
      </div>

      <!-- 分页器 -->
      <div v-show="!loading && total > 0" class="pay-pager">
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

    <!-- 资金工具：两个小节共用一个外框，避免底部两块面板与「支付流水」割裂 -->
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">资金工具</div>
          <div class="panel-sub">对账核账与管理员直接退款的运维入口（仅对账与兜底退款，日常处理请在上方流水操作）</div>
        </div>
      </div>

      <div class="tool-sections">
        <!-- 小节 1：每日对账 -->
        <section class="tool-sec">
          <div class="tool-sec__head">
            <span class="tool-sec__idx">01</span>
            <div>
              <div class="tool-sec__title">每日对账</div>
              <div class="tool-sec__sub">本地 PAID 流水 vs 模拟平台账单（含退款与漏账检测）</div>
            </div>
          </div>
          <div class="recon-bar">
            <el-date-picker v-model="reconDate" type="date" size="small" value-format="YYYY-MM-DD"
                            placeholder="选择日期" style="width: 200px" @change="runReconcile" />
            <el-button class="primary-btn" size="small" :loading="reconLoading" @click="runReconcile"
                       style="margin-left: 10px">执行对账</el-button>
          </div>
          <div v-if="recon" class="recon-result">
            <div class="recon-stat">
              <span class="recon-num">{{ recon.count }}</span>
              <span class="recon-lbl">笔已支付</span>
            </div>
            <div class="recon-stat">
              <span class="recon-num">¥{{ recon.total }}</span>
              <span class="recon-lbl">对账总额</span>
            </div>
            <div class="recon-stat">
              <span class="recon-num">¥{{ recon.refundTotal ?? 0 }}</span>
              <span class="recon-lbl">当日退款（{{ recon.refundCount ?? 0 }} 笔）</span>
            </div>
            <div class="recon-stat">
              <span class="recon-num">¥{{ recon.pendingRefundTotal ?? 0 }}</span>
              <span class="recon-lbl">待审核退款（{{ recon.pendingRefundCount ?? 0 }} 笔）</span>
            </div>
            <div class="recon-stat" :class="{ 'recon-stat--danger': (recon.leakCount || 0) > 0 }">
              <span class="recon-num">{{ recon.leakCount || 0 }}</span>
              <span class="recon-lbl">漏账笔数</span>
            </div>
            <div class="recon-stat recon-stat--full">
              <span class="recon-lbl">对账日期</span>
              <span class="recon-val mono">{{ recon.date }}</span>
            </div>
            <div v-if="recon.diffs && recon.diffs.length" class="recon-diff">
              <div class="recon-diff__title">⚠️ 差异 / 漏账</div>
              <div v-for="(d, i) in recon.diffs" :key="i" class="recon-diff__item">{{ d }}</div>
              <el-button v-if="(recon.leakCount || 0) > 0" size="small" type="danger"
                         :loading="fixing" style="margin-top: 8px; width: 100%"
                         @click="fixLeaks">一键补退全部漏账</el-button>
            </div>
            <div v-else class="recon-ok">✓ 对账一致，无差异、无漏账</div>
          </div>
          <div v-else-if="reconLoading" class="tool-sec__empty">对账执行中…</div>
          <div v-else class="tool-sec__empty">选择日期后点击「执行对账」，结果将在此展示</div>
        </section>

        <!-- 小节 2：退款操作 -->
        <section class="tool-sec">
          <div class="tool-sec__head">
            <span class="tool-sec__idx">02</span>
            <div>
              <div class="tool-sec__title">退款操作</div>
              <div class="tool-sec__sub">按订单号发起退款（仅已支付订单），管理员直接退款不区分快递是否送达</div>
            </div>
          </div>
          <div class="refund-form">
            <div class="form-row">
              <div class="form-label">订单号</div>
              <el-input v-model="refundForm.orderNo" size="small" placeholder="输入 orderNo"
                        class="form-input" @keyup.enter="doRefund" />
            </div>
            <div class="form-row">
              <div class="form-label">退款原因</div>
              <el-input v-model="refundForm.reason" size="small" placeholder="可选" class="form-input" />
            </div>
            <div class="form-row">
              <div class="form-label" />
              <el-button class="primary-btn--alt form-input" size="small" :loading="refundLoading"
                         @click="doRefund">发起退款</el-button>
            </div>
          </div>
          <div class="refund-hint">
            管理员退款为<b class="warn-text">直接退款</b>，不区分快递是否送达。<br>
            用户端退款规则：<b class="warn-text">仅「已下单未揽收」可自助退款</b>；
            快递<b>已揽收</b>（运输中 / 派送中 / 已签收 / 异常件）→ 一律转「待审核」需管理员同意。
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api'

const STATUS_LABEL = {
  PENDING: '待支付', PAID: '已支付', REFUNDING: '待审核退款申请',
  REFUNDED: '已退款', FAILED: '失败'
}
const STATUS_TYPE = {
  PENDING: 'warning', PAID: 'success', REFUNDING: 'warning', REFUNDED: '', FAILED: 'danger'
}

/** 运单状态中文（与用户端 logistics 状态码对齐） */
const WAYBILL_CN = {
  CREATED: '已下单', COLLECTED: '已揽收', TRANSPORT: '运输中',
  DISPATCH: '派送中', SIGNED: '已签收', EXCEPTION: '异常',
  CANCELLED: '已取消', UNKNOWN: '状态未知'
}
/** 已送达（与后端 WaybillStatusService.DELIVERED_STATUSES 保持一致） */
const DELIVERED = ['SIGNED', 'DISPATCH']

function waybillStatusCn(s) { return WAYBILL_CN[s] || s || '—' }
function isDelivered(s) { return DELIVERED.includes(String(s || '').toUpperCase()) }

const all = ref([])
const rows = ref([])
const search = ref('')
const loading = ref(true)
const page = ref(1)
const size = ref(10)
const total = ref(0)

const reconDate = ref('')
const recon = ref(null)
const reconLoading = ref(false)
const fixing = ref(false)

const refundForm = ref({ orderNo: '', reason: '' })
const refundLoading = ref(false)
const rowRefunding = ref('')   // 正在退款的订单号（行内按钮 loading）
const auditing = ref('')       // 正在审核的订单号（同意/驳回按钮 loading）

async function load() {
  loading.value = true
  try {
    const resp = await adminApi.paymentList(page.value, size.value)
    all.value = resp.data?.items || []
    total.value = resp.data?.total ?? all.value.length
    applyFilter()
  } catch (e) {
    ElMessage.error('加载支付流水失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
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
  const q = (search.value || '').trim().toLowerCase()
  rows.value = q
    ? all.value.filter(p =>
        (p.orderNo || '').toLowerCase().includes(q) ||
        (p.expressNo || '').toLowerCase().includes(q))
    : all.value
}

async function runReconcile() {
  if (!reconDate.value) { ElMessage.warning('请先选择日期'); return }
  reconLoading.value = true
  try {
    const resp = await adminApi.paymentReconcile(reconDate.value)
    recon.value = resp.data
    if (resp.data && resp.data.diffs && resp.data.diffs.length) {
      ElMessage.warning('对账存在 ' + resp.data.diffs.length + ' 条差异/漏账')
    } else if (resp.data) {
      ElMessage.success('对账一致，无漏账')
    }
  } catch (e) {
    ElMessage.error('对账失败：' + (e.response?.data?.message || e.message))
  } finally {
    reconLoading.value = false
  }
}

/**
 * 一键补退全部漏账：把「订单/运单已取消但支付仍是 PAID」的脏数据强制退款。
 * 正常取消流程会自动联动退款，命中即说明有异常断链，必须人工兜底。
 */
async function fixLeaks() {
  fixing.value = true
  try {
    const resp = await adminApi.paymentFixLeaks({})
    const n = resp.data?.fixedCount ?? 0
    if (n > 0) {
      ElMessage.success('已补退 ' + n + ' 笔漏账')
    } else {
      ElMessage.info('没有可补退的漏账')
    }
    await runReconcile()
    await load()
  } catch (e) {
    ElMessage.error('补退失败：' + (e.response?.data?.message || e.message))
  } finally {
    fixing.value = false
  }
}

async function doRefund() {
  const no = (refundForm.value.orderNo || '').trim()
  if (!no) { ElMessage.warning('请输入订单号'); return }
  refundLoading.value = true
  try {
    await adminApi.paymentRefund(no, refundForm.value.reason)
    ElMessage.success('退款成功：' + no)
    refundForm.value = { orderNo: '', reason: '' }
    await load()
  } catch (e) {
    ElMessage.error('退款失败：' + explainRefundError(e))
  } finally {
    refundLoading.value = false
  }
}

/**
 * 审核用户提交的退款申请（status = REFUNDING）。
 * 同意 → REFUNDED；驳回 → 回到 PAID（用户仍保留该笔支付记录）。
 */
async function doAudit(p, approve) {
  const no = p.orderNo
  let remark = ''
  try {
    const { value } = await ElMessageBox.prompt(
      approve
        ? `同意为订单 ${no} 退款 ¥${p.amount}？同意后款项将原路退回，操作不可撤销。`
        : `驳回订单 ${no} 的退款申请？驳回后订单恢复为已支付状态。`,
      approve ? '同意退款' : '驳回申请',
      {
        confirmButtonText: approve ? '确认同意' : '确认驳回',
        cancelButtonText: '取消',
        type: approve ? 'warning' : 'info',
        inputPlaceholder: approve ? '审核备注（选填）' : '请填写驳回原因（用户可见）',
        inputValue: approve ? '' : '已核实：商品已签收且不符合退款条件',
      }
    )
    remark = value || ''
  } catch { return }
  auditing.value = no
  try {
    await adminApi.paymentAudit(no, approve, remark)
    ElMessage.success(approve ? '已同意退款：' + no : '已驳回申请：' + no)
    await load()
  } catch (e) {
    ElMessage.error('审核失败：' + explainRefundError(e))
  } finally {
    auditing.value = ''
  }
}

/** 流水卡片行内退款：填好表单直接复用同一套逻辑 */
async function rowRefund(p) {
  const no = p.orderNo
  try {
    await ElMessageBox.confirm(
      `确认为订单 ${no} 退款 ¥${p.amount}？退款后不可撤销。`,
      '发起退款',
      { confirmButtonText: '确认退款', cancelButtonText: '取消', type: 'warning' }
    )
  } catch { return }
  rowRefunding.value = no
  try {
    await adminApi.paymentRefund(no, '管理端操作退款')
    ElMessage.success('退款成功：' + no)
    await load()
  } catch (e) {
    ElMessage.error('退款失败：' + explainRefundError(e))
  } finally {
    rowRefunding.value = ''
  }
}

/**
 * 把后端的业务异常翻译成人话。
 * 之前统一显示「服务端异常」，排查时完全看不出是哪一步失败。
 */
function explainRefundError(e) {
  const body = e?.response?.data
  const msg = body?.message || ''
  // 全局兜底文案里包着「服务端异常」时，优先用更具体的业务提示
  if (!msg || msg.includes('服务端异常') || msg.includes('系统异常')) {
    return '该订单不存在支付流水（用户端尚未支付），无法退款'
  }
  return msg
}

function statusLabel(s) { return STATUS_LABEL[s] || s || '—' }
function statusType(s) { return STATUS_TYPE[s] || 'info' }
function formatTime(t) {
  if (!t) return '—'
  const d = new Date(t)
  if (isNaN(d.getTime())) return String(t)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

load()
</script>

<style scoped>
.payments { display: flex; flex-direction: column; gap: 18px; }
.panel { background: rgba(15,23,42,0.45); border: 1px solid var(--line); border-radius: 16px; padding: 20px 22px; }
.panel--sub { flex: 1; min-width: 300px; }
.panel-head { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; flex-wrap: wrap; }
.panel-title { font-size: 18px; font-weight: 700; color: #fff; letter-spacing: 1px; }
.panel-sub { font-size: 12px; color: var(--text-3); margin-top: 4px; }
.head-spacer { flex: 1; }

/* 资金工具：内部两个小节，共用外框，上下堆叠 */
.tool-sections { display: flex; flex-direction: column; gap: 14px; }
.tool-sec {
  padding: 16px 18px;
  border-radius: 12px;
  background: rgba(2,6,23,0.42);
  border: 1px solid rgba(56,189,248,0.14);
}
.tool-sec__head { display: flex; align-items: flex-start; gap: 10px; margin-bottom: 14px; }
.tool-sec__idx {
  flex-shrink: 0;
  width: 26px; height: 26px;
  display: inline-flex; align-items: center; justify-content: center;
  border-radius: 8px;
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  color: #fff; font-size: 12px; font-weight: 700; letter-spacing: .5px;
}
.tool-sec__title { font-size: 15px; font-weight: 700; color: #fff; letter-spacing: .5px; }
.tool-sec__sub { font-size: 11.5px; color: var(--text-3); margin-top: 3px; line-height: 1.6; }
.tool-sec__empty {
  padding: 14px 12px;
  border-radius: 10px;
  background: rgba(15,23,42,0.5);
  border: 1px dashed rgba(56,189,248,0.2);
  color: var(--text-3);
  font-size: 12.5px;
  text-align: center;
}
.recon-bar { display: flex; align-items: center; flex-wrap: wrap; margin-bottom: 14px; }

.pay-list { display: flex; flex-direction: column; gap: 12px; }
.pay-card { padding: 16px 18px; background: rgba(15,23,42,0.7); border: 1px solid rgba(56,189,248,0.12); border-radius: 12px; position: relative; overflow: hidden; }
/* 待审核退款申请：橙色左边框 + 轻微高亮，管理员一眼能看到要处理什么 */
.pay-card.is-refunding {
  border-color: rgba(251,146,60,0.45);
  background: rgba(251,146,60,0.06);
  box-shadow: 0 0 0 1px rgba(251,146,60,0.12), 0 6px 20px rgba(251,146,60,0.08);
}

/* 用户退款申请详情块 */
.warn-text { color: #fdba74; font-weight: 600; }
.apply-box {
  margin: 12px 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: rgba(2,6,23,0.5);
  border: 1px dashed rgba(251,146,60,0.35);
}
.apply-box--done { border-style: solid; border-color: rgba(148,163,184,0.25); }
.apply-box .ab-title { font-size: 13px; font-weight: 600; color: #fdba74; margin-bottom: 8px; }
.apply-box--done .ab-title { color: var(--text-2); }
.apply-box .ab-row { display: flex; gap: 10px; font-size: 12.5px; line-height: 1.9; }
.apply-box .ab-l { color: var(--text-3); width: 66px; flex-shrink: 0; letter-spacing: 1px; }
.apply-box .ab-v { color: var(--text-2); flex: 1; word-break: break-all; }
.apply-box .ab-tip { margin-left: 8px; font-size: 11.5px; color: #fdba74; }

/* 审核按钮 */
.audit-ok-btn, .audit-no-btn { margin-left: 8px !important; }
.audit-ok-btn {
  background: rgba(34,197,94,0.16) !important;
  border: 1px solid rgba(34,197,94,0.45) !important;
  color: #86efac !important;
  transition: all .18s ease !important;
}
.audit-ok-btn:hover { background: rgba(34,197,94,0.26) !important; transform: translateY(-1px); }
.audit-no-btn {
  background: rgba(148,163,184,0.14) !important;
  border: 1px solid rgba(148,163,184,0.42) !important;
  color: #cbd5e1 !important;
  transition: all .18s ease !important;
}
.audit-no-btn:hover { background: rgba(148,163,184,0.24) !important; transform: translateY(-1px); }
.pay-card::before { content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px; background: linear-gradient(180deg, #38bdf8, #a78bfa); }
.pay-head { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.pay-order { font-size: 15px; font-weight: 700; color: #fff; letter-spacing: .5px; }
.refund-inline-btn {
  background: rgba(248,113,113,0.12) !important;
  border: 1px solid rgba(248,113,113,0.4) !important;
  color: #fca5a5 !important; letter-spacing: 1px;
  transition: background .2s ease, transform .12s ease;
}
.refund-inline-btn:hover { background: rgba(248,113,113,0.22) !important; transform: translateY(-1px); }
.pay-body { display: flex; gap: 18px; flex-wrap: wrap; }
.pay-col { flex: 1; min-width: 140px; }
.pay-col--right { text-align: right; }
.pay-label { font-size: 11px; color: var(--text-3); letter-spacing: 1.5px; margin-bottom: 4px; }
.pay-amount { font-size: 16px; font-weight: 700; color: #f8fafc; }
.pay-val { font-size: 14px; color: var(--text); font-weight: 500; }
.pay-addr { font-size: 11px; color: var(--text-3); margin-top: 4px; }

/* 分页器 */
.pay-pager { display: flex; justify-content: center; margin-top: 18px; }
.pay-pager :deep(.el-pagination) {
  --el-pagination-bg-color: rgba(15,23,42,0.6);
  --el-pagination-text-color: var(--text-2);
  --el-pagination-button-color: var(--text-2);
  --el-pagination-button-bg-color: rgba(56,189,248,0.08);
  --el-pagination-button-disabled-color: var(--text-3);
  --el-pagination-button-disabled-bg-color: rgba(255,255,255,0.03);
  --el-pagination-hover-color: var(--accent-1);
}
.pay-pager :deep(.el-pagination .el-pager li.is-active) {
  background: linear-gradient(90deg, var(--accent-1), var(--accent-2));
  color: #fff; font-weight: 700; border-radius: 6px;
}
.pay-pager :deep(.el-pagination .el-pager li) {
  background: rgba(56,189,248,0.08); color: var(--text-2); border-radius: 6px;
}
.pay-pager :deep(.el-pagination .btn-prev),
.pay-pager :deep(.el-pagination .btn-next) {
  background: rgba(56,189,248,0.08); border-radius: 6px;
}
.pay-pager :deep(.el-pagination .el-pagination__total),
.pay-pager :deep(.el-pagination .el-pagination__jump) { color: var(--text-3); }

/* 列表加载占位 */
.list-loading { display: flex; align-items: center; justify-content: center; padding: 50px 0; }
.list-loading__box { display: inline-flex; align-items: center; gap: 10px; color: var(--text-2); font-size: 14px; }
.spinner {
  display: inline-block; width: 18px; height: 18px;
  border: 2px solid rgba(56,189,248,0.3); border-top-color: #38bdf8;
  border-radius: 50%; animation: spin .8s linear infinite;
  margin-right: 8px; vertical-align: middle;
}
@keyframes spin { to { transform: rotate(360deg); } }

.recon-form { margin-bottom: 14px; }
.recon-result { display: flex; flex-wrap: wrap; gap: 12px; }
.recon-stat { flex: 1; min-width: 110px; padding: 12px 14px; border-radius: 10px; background: rgba(56,189,248,0.06); border: 1px solid rgba(56,189,248,0.18); display: flex; flex-direction: column; gap: 4px; }
.recon-stat--full { flex-basis: 100%; flex-direction: row; align-items: center; justify-content: space-between; }
/* 漏账笔数 > 0 时标红：这是必须立刻处理的数据不一致 */
.recon-stat--danger { background: rgba(248,113,113,0.12); border-color: rgba(248,113,113,0.45); }
.recon-stat--danger .recon-num { color: #fca5a5; }
.recon-num { font-size: 20px; font-weight: 700; color: #fff; font-family: "Cascadia Code", "JetBrains Mono", monospace; }
.recon-lbl { font-size: 11px; color: var(--text-3); letter-spacing: 1px; }
.recon-val { font-size: 14px; color: var(--text); }
.recon-ok { flex-basis: 100%; padding: 10px 14px; border-radius: 8px; background: rgba(52,211,153,0.12); border: 1px solid rgba(52,211,153,0.3); color: #6ee7b7; font-size: 13px; }
.recon-diff { flex-basis: 100%; padding: 10px 14px; border-radius: 8px; background: rgba(248,113,113,0.1); border: 1px solid rgba(248,113,113,0.3); }
.recon-diff__title { font-size: 13px; color: #fca5a5; margin-bottom: 6px; }
.recon-diff__item { font-size: 12px; color: #fecaca; padding: 2px 0; }

.refund-form { margin-bottom: 12px; }
.form-row { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; }
.form-label { width: 72px; font-size: 13px; color: var(--text-2); flex-shrink: 0; }
.form-input { flex: 1; }
.refund-hint { font-size: 11px; color: var(--text-3); line-height: 1.6; padding: 10px 12px; border-radius: 8px; background: rgba(15,23,42,0.5); border: 1px dashed rgba(56,189,248,0.2); }
</style>
