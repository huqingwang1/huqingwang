<template>
  <div class="orders">
    <div class="panel">
      <div class="panel-head">
        <div>
          <div class="panel-title">我的订单</div>
          <div class="panel-sub">查询 / 寄递记录与运单状态（点击订单可编辑或取消）</div>
        </div>
        <div class="head-spacer" />
        <el-button class="ops-btn" :class="{'is-active': loading}" :loading="loading" size="small" @click="load">
          <span v-if="!loading" class="ops-btn__icon">↻</span>
          刷 新
        </el-button>
      </div>

      <el-empty v-if="!loading && rows.length === 0" description="还没有订单，去「寄件下单」创建一笔吧" />

      <div v-else class="order-list" :class="{'is-loading': loading}">
        <div v-for="o in rows" :key="o.id" class="order-card" @click="openDrawer(o)">
          <div class="oc-head">
            <div class="oc-no mono">{{ o.orderNo }}</div>
            <el-tag size="small" effect="dark" :type="statusType(o.status)" round>{{ statusLabel(o.status) }}</el-tag>
          </div>
          <div class="oc-body">
            <div class="oc-col">
              <div class="oc-label">收件人</div>
              <div class="oc-val">{{ o.receiverName }} · {{ maskPhone(o.receiverPhone) }}</div>
              <div class="oc-addr">{{ o.receiverAddr }}</div>
            </div>
            <div class="oc-col">
              <div class="oc-label">物品 / 重量</div>
              <div class="oc-val">{{ o.goodsDesc || '—' }} · {{ o.weight }} kg</div>
              <div class="oc-addr">预估运费 ¥{{ o.fee }}</div>
            </div>
            <div class="oc-col oc-col--right">
              <div class="oc-label">运单号</div>
              <div class="oc-val mono">{{ o.expressNo || '待生成' }}</div>
              <div class="oc-addr">{{ formatTime(o.createdAt) }}</div>
            </div>
          </div>
          <div class="oc-foot">
            <span class="hint">点击卡片查看详情 / 编辑 / 取消 →</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawerOpen" direction="rtl" size="520px" :with-header="false" :close-on-click-modal="true" :close-on-press-escape="true" :before-close="onBeforeClose">
      <div class="drawer" v-if="current">
        <!-- 头部 -->
        <div class="dr-head">
          <div class="dr-head-info">
            <div class="dr-title">订单详情</div>
            <div class="dr-sub mono">{{ current.orderNo }}</div>
          </div>
          <div class="head-spacer" />
          <el-tag effect="dark" :type="statusType(current.status)" round>{{ statusLabel(current.status) }}</el-tag>
          <!-- 显眼的大圆圈 X 按钮，悬停变红，可作主关闭入口 -->
          <button class="dr-close-btn" type="button" @click="closeDrawer" title="关闭（也可按 ESC）" aria-label="关闭订单详情">
            <span class="dr-close-x">×</span>
          </button>
        </div>

        <!-- 基本信息（只读） -->
        <div class="dr-card">
          <div class="dr-card-title">基本信息</div>
          <div class="dr-grid">
            <div class="dr-cell"><div class="dr-label">运单号</div><div class="dr-val mono">{{ current.expressNo || '待生成' }}</div></div>
            <div class="dr-cell"><div class="dr-label">下单时间</div><div class="dr-val">{{ formatTime(current.createdAt) }}</div></div>
            <div class="dr-cell"><div class="dr-label">物品</div><div class="dr-val">{{ current.goodsDesc || '—' }}</div></div>
            <div class="dr-cell"><div class="dr-label">重量 / 运费</div><div class="dr-val">{{ current.weight }} kg · ¥{{ current.fee }}</div></div>
            <div class="dr-cell dr-cell--full"><div class="dr-label">寄件人</div><div class="dr-val">{{ current.senderName }} · {{ maskPhone(current.senderPhone) }}<br />{{ current.senderAddr }}</div></div>
          </div>
        </div>

        <!-- 收件人信息（可编辑） -->
        <div class="dr-card">
          <div class="dr-card-title">收件人信息 <span class="hint-inline">（{{ editable ? '可编辑' : '当前状态不可编辑' }}）</span></div>
          <div class="dr-form">
            <div class="dr-row">
              <div class="dr-label">姓名</div>
              <el-input v-model="form.receiverName" :disabled="!editable" size="small" maxlength="32" placeholder="收件人姓名" />
            </div>
            <div class="dr-row">
              <div class="dr-label">电话</div>
              <el-input v-model="form.receiverPhone" :disabled="!editable" size="small" maxlength="11" placeholder="11位手机号" />
            </div>
            <div class="dr-row">
              <div class="dr-label">地址</div>
              <el-input v-model="form.receiverAddr" :disabled="!editable" type="textarea" :rows="2" maxlength="200" placeholder="完整收货地址" />
            </div>
            <div class="dr-row">
              <div class="dr-label">备注</div>
              <el-input v-model="form.note" :disabled="!editable" type="textarea" :rows="2" maxlength="500" placeholder="备注（选填，≤500 字）" show-word-limit />
            </div>
          </div>
        </div>

        <!-- 支付 / 退款 -->
        <div class="dr-card" v-if="current.status !== 'CANCELLED'">
          <div class="dr-card-title">支付与退款</div>

          <!-- 支付状态条 -->
          <div class="pay-state" :class="'ps-' + (payInfo?.status || 'NONE').toLowerCase()">
            <span class="ps-icon">{{ payIcon }}</span>
            <div class="ps-text">
              <div class="ps-main">{{ payLabel }}</div>
              <div class="ps-sub" v-if="payInfo">
                金额 <b class="mono">¥{{ payInfo.amount }}</b>
                <template v-if="payInfo.channel"> · {{ channelLabel(payInfo.channel) }}</template>
                <template v-if="payInfo.tradeNo"> · 流水号 <span class="mono">{{ payInfo.tradeNo }}</span></template>
                <template v-if="payInfo.paidAt"> · {{ formatTime(payInfo.paidAt) }}</template>
              </div>
              <div class="ps-sub" v-else>应付运费 <b class="mono">¥{{ current.fee || '0.00' }}</b></div>
            </div>
          </div>

          <!-- 未支付：选支付方式 + 立即支付 -->
          <div v-if="!payInfo" class="pay-box">
            <div class="pay-label">支付方式</div>
            <div class="pay-channels">
              <div v-for="c in CHANNELS" :key="c.key"
                   class="pay-channel" :class="{ on: channel === c.key }"
                   @click="channel = c.key">
                <span class="pc-icon">{{ c.icon }}</span>
                <span class="pc-name">{{ c.name }}</span>
                <span class="pc-check" v-if="channel === c.key">✓</span>
              </div>
            </div>
            <el-button class="primary-btn" size="large" style="width:100%;"
                       :loading="paying" @click="doPay">
              <span v-if="!paying" class="ops-btn__icon">💳</span>
              {{ paying ? '支付中…' : '立即支付 ¥' + (current.fee || '0.00') }}
            </el-button>
          </div>

          <!-- 已支付：按快递是否送达，决定「直接退款」还是「申请退款（需审核）」 -->
          <div v-else-if="payInfo.status === 'PAID'" class="pay-box">
            <div class="pay-hint">
              <template v-if="refundCheck && refundCheck.needAudit">
                <b class="warn-text">{{ refundCheck.hint }}</b>
              </template>
              <template v-else-if="refundCheck">
                {{ refundCheck.hint }}
              </template>
              <template v-else>
                款项已支付完成，如需退货请申请退款，退款将原路返回。
              </template>
            </div>
            <el-button class="danger-btn" size="large" style="width:100%;"
                       :loading="refunding" @click="doRefund">
              <span v-if="!refunding" class="ops-btn__icon">↩</span>
              {{ refundBtnText }}
            </el-button>
          </div>

          <!-- 退款审核中：等待管理员处理 -->
          <div v-else-if="payInfo.status === 'REFUNDING'" class="pay-box">
            <div class="pay-hint">
              <div class="review-pending">
                <span class="rp-icon">⏳</span>
                <div>
                  <b class="warn-text">退款申请审核中</b>
                  <div class="rp-sub">
                    快递已送达，退款需管理员核实后原路退回。
                    <template v-if="payInfo.refundAppliedAt">
                      提交于 {{ formatTime(payInfo.refundAppliedAt) }}
                    </template>
                    <template v-if="payInfo.refundReason"> · 理由：{{ payInfo.refundReason }}</template>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <div v-else-if="payInfo.status === 'REFUNDED'" class="pay-hint">
            该订单已完成退款，款项将按原支付渠道退回，请注意查收。
          </div>
          <div v-else-if="payInfo.status === 'PENDING'" class="pay-hint">
            支付处理中…如长时间未到账请刷新页面，或联系客服。
          </div>
        </div>

        <!-- 操作按钮 -->
        <div class="dr-actions">
          <el-button v-if="editable" class="primary-btn" size="large" style="width: 100%;" :loading="saving" @click="save">保 存 修 改</el-button>
          <el-button v-if="cancellable" class="danger-btn" :loading="cancelling" @click="cancel">取消订单</el-button>
          <el-button class="close-btn" @click="closeDrawer">关 闭</el-button>
          <div v-if="!editable && !cancellable" class="dr-locked">
            {{ current.status === 'CANCELLED' ? '订单已取消，操作不可恢复' : '订单已进入发货流程，如需变更请走「转人工」' }}
          </div>
        </div>

        <!-- 物流轨迹 -->
        <div class="dr-card">
          <div class="dr-card-title">物流轨迹</div>
          <div v-if="!current.expressNo" class="empty-track">运单生成中…</div>
          <div v-else-if="trackLoading" class="empty-track">加载中…</div>
          <div v-else-if="!track || track.length === 0" class="empty-track">暂无轨迹数据</div>
          <div v-else class="track-timeline">
            <div v-for="(t, i) in track" :key="i" class="track-node" :class="{ first: i === 0 }">
              <div class="track-dot" />
              <div class="track-line" v-if="i !== track.length - 1" />
              <div class="track-content">
                <div class="track-desc">{{ t.desc || t.description || t.context || t.status || '—' }}</div>
                <div class="track-time">{{ formatTime(t.time || t.acceptTime) || '—' }}</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api'

const rows = ref([])
const loading = ref(false)
const drawerOpen = ref(false)
const current = ref(null)
const form = ref({ receiverName: '', receiverPhone: '', receiverAddr: '', note: '' })
const saving = ref(false)
const cancelling = ref(false)
const track = ref([])
const trackLoading = ref(false)
// 表单脏标记：标记收件人信息是否被改过，用于"点击框外/ESC/关闭"时防丢数据
const dirty = ref(false)
let _origForm = ''

// 监听表单变化
watch(form, (v) => {
  dirty.value = current.value ? JSON.stringify(v) !== _origForm : false
}, { deep: true })

const editable = computed(() =>
  current.value && ['CREATED', 'PAID', 'WAYBILL_PENDING', 'WAYBILL_CREATED'].includes(current.value.status))
const cancellable = computed(() =>
  current.value && ['CREATED', 'PAID', 'WAYBILL_PENDING', 'WAYBILL_CREATED'].includes(current.value.status))

// ─────────── 支付 / 退款 ───────────
const payInfo = ref(null)      // 该订单的支付流水（无则 null = 未支付）
const payLoading = ref(false)
const paying = ref(false)
const refunding = ref(false)
const refundCheck = ref(null)  // 退款可行性预判 {needAudit, hint, waybillStatus}
const channel = ref('MOCK')

// 仅保留「演示支付」一种方式（不接真实支付渠道）
const CHANNELS = [
  { key: 'MOCK', name: '演示支付', icon: '🧪' },
]

// 历史流水里可能残留已下线的渠道（微信/支付宝/余额），仍需能显示中文名
const CHANNEL_NAMES = {
  MOCK: '演示支付',
  WECHAT: '微信支付',
  ALIPAY: '支付宝',
  BALANCE: '余额支付',
}

function channelLabel(k) {
  return CHANNEL_NAMES[k] || k
}

const payLabel = computed(() => {
  const s = payInfo.value?.status
  if (s === 'PAID') return '支付成功'
  if (s === 'REFUNDING') return '退款审核中'
  if (s === 'REFUNDED') return '已退款'
  if (s === 'PENDING') return '支付处理中'
  return '待支付'
})
const payIcon = computed(() => {
  const s = payInfo.value?.status
  if (s === 'PAID') return '✅'
  if (s === 'REFUNDED') return '↩'
  if (s === 'PENDING') return '⏳'
  return '💰'
})

/** 查该订单的支付流水。查不到 = 未支付（不算错误）。 */
async function loadPay(o) {
  payInfo.value = null
  refundCheck.value = null
  if (!o || !o.orderNo) return
  payLoading.value = true
  try {
    const r = await api.payStatus(o.orderNo)
    payInfo.value = r.data || null
  } catch (_) {
    // 订单不存在支付流水属于正常情况，静默
    payInfo.value = null
  } finally {
    payLoading.value = false
  }
  // 已支付时才需要判断退款走哪条路（决定按钮文案 + 是否需审核）
  if (payInfo.value?.status === 'PAID') {
    try {
      const r = await api.refundPrecheck(o.orderNo)
      refundCheck.value = r.data || null
    } catch (_) {
      refundCheck.value = null   // 预判失败不阻塞，退款时后端仍会再判一次
    }
  }
}

/** 退款按钮文案：已送达 → 强调需审核；未送达 → 强调即时到账 */
const refundBtnText = computed(() => {
  if (refunding.value) return '提交中…'
  return refundCheck.value?.needAudit ? '申请退款（需审核）' : '申请退款（立即到账）'
})

/** 预下单 → 发起支付 */
async function doPay() {
  if (!current.value) return
  paying.value = true
  try {
    // ① 预下单（创建 PENDING 流水，返回支付信息）
    await api.prepay({
      orderNo: current.value.orderNo,
      expressNo: current.value.expressNo,
      amount: current.value.fee,
      channel: channel.value,
    })
    // ② 发起支付（mock 平台扣款成功 → PAID）
    //    ⚠️ 必须与 prepay 一样传 payload 对象，不能用位置参数
    const r = await api.pay({
      orderNo: current.value.orderNo,
      expressNo: current.value.expressNo,
      amount: current.value.fee,
      channel: channel.value,
    })
    payInfo.value = r.data || null
    ElMessage.success('支付成功！金额 ¥' + (current.value.fee || '0.00'))
    // 刷新订单状态（后端会把 CREATED → PAID）
    await load()
    const fresh = rows.value.find(x => x.orderNo === current.value.orderNo)
    if (fresh) current.value = { ...fresh }
    window.dispatchEvent(new Event('app:refresh-unread'))
  } catch (e) {
    ElMessage.error('支付失败：' + (e.response?.data?.message || e.message))
    await loadPay(current.value)
  } finally {
    paying.value = false
  }
}

/**
 * 申请退款。
 * 分流由后端按运单状态决定（前端不自己判断，避免规则双份维护）：
 *   未送达 → PAID 直接变 REFUNDED（立即到账）
 *   已送达 → PAID 变 REFUNDING（等管理员审核）
 * 所以提交后必须看返回的 status 来决定提示文案。
 */
async function doRefund() {
  if (!current.value) return
  const needAudit = refundCheck.value?.needAudit
  try {
    const { value } = await ElMessageBox.prompt(
      needAudit
        ? `订单 ${current.value.orderNo} 金额 ¥${payInfo.value?.amount || current.value.fee}。` +
          `快递已送达，退款需管理员核实后原路退回。`
        : `确认对订单 ${current.value.orderNo} 申请退款？金额 ¥${payInfo.value?.amount || current.value.fee}，` +
          `款项将立即原路退回。`,
      needAudit ? '申请退款（需审核）' : '确认退款',
      {
        confirmButtonText: needAudit ? '提交申请' : '确认退款',
        cancelButtonText: '再想想',
        inputPlaceholder: needAudit ? '退款原因（便于管理员审核，建议填写）' : '退款原因（选填）',
        inputValue: needAudit ? '快递已送达，用户申请退款' : '用户申请退款',
      }
    )
    refunding.value = true
    const r = await api.refund(current.value.orderNo, value || '')
    const st = r.data?.status
    payInfo.value = r.data || payInfo.value
    refundCheck.value = null
    if (st === 'REFUNDING') {
      ElMessage.info('退款申请已提交，等待管理员审核')
    } else {
      ElMessage.success('退款成功，款项将原路退回')
    }
    await loadPay(current.value)
    window.dispatchEvent(new Event('app:refresh-unread'))
  } catch (e) {
    if (e === 'cancel' || e === 'close') return
    ElMessage.error('退款失败：' + (e.response?.data?.message || e.message))
  } finally {
    refunding.value = false
  }
}

// 有关闭意图时（点框外 / ESC / 点 X / 点"关闭"），有未保存修改则弹确认，否则直接关
function confirmClose(onConfirm, onCancel) {
  if (!dirty.value) { onConfirm(); return }
  ElMessageBox.confirm('收件人信息已修改但尚未保存，确定要关闭并放弃修改吗？', '未保存的修改', {
    type: 'warning',
    confirmButtonText: '放弃修改',
    cancelButtonText: '继续编辑',
  }).then(() => onConfirm()).catch(() => onCancel && onCancel())
}
// 顶部 X / 底部"关闭"按钮走这里
function closeDrawer() { confirmClose(() => { drawerOpen.value = false }) }
// 点遮罩层 / 按 ESC（Element Plus 内部触发 before-close）走这里
function onBeforeClose(done) { confirmClose(() => done(), () => done(false)) }

async function load() {
  loading.value = true
  try {
    const r = await api.myOrders()
    rows.value = (r.data || []).slice().reverse()
  } catch (e) {
    ElMessage.error('加载订单失败：' + (e.response?.data?.message || e.message))
  } finally {
    loading.value = false
  }
}

async function openDrawer(o) {
  current.value = o
  form.value = {
    receiverName: o.receiverName || '',
    receiverPhone: o.receiverPhone || '',
    receiverAddr: o.receiverAddr || '',
    note: o.note || '',
  }
  _origForm = JSON.stringify(form.value)
  dirty.value = false
  drawerOpen.value = true
  track.value = []
  // 加载该订单的支付流水（未支付时 payInfo=null，前端显示支付区块）
  loadPay(o)
  if (o.expressNo) {
    trackLoading.value = true
    try {
      // logistics /waybills/{no}/track 返回 {code,message,data:{expressNo,company,status,eta,traces:[...]}}
      // ⚠️ 轨迹数组在 data.traces 里，不是 data 本身 —— 取错层会渲染出空时间线
      const r = await api.track(o.expressNo)
      const d = (r && typeof r === 'object' && r.data) ? r.data : r
      const list = Array.isArray(d) ? d : d?.traces
      track.value = Array.isArray(list) ? list.slice().reverse() : []
    } catch (e) {
      track.value = []
      ElMessage.warning('物流轨迹加载失败：' + (e.response?.data?.message || e.message))
    } finally {
      trackLoading.value = false
    }
  }
}

async function save() {
  if (!current.value) return
  saving.value = true
  try {
    const r = await api.updateOrder(current.value.id, form.value)
    // 合并回 current 和 rows
    const updated = r.data || r
    current.value = { ...current.value, ...updated }
    const idx = rows.value.findIndex(x => x.id === current.value.id)
    if (idx >= 0) rows.value[idx] = { ...rows.value[idx], ...updated }
    _origForm = JSON.stringify(form.value)
    dirty.value = false
    ElMessage.success('保存成功')
  } catch (e) {
    ElMessage.error('保存失败：' + (e.response?.data?.message || e.message))
  } finally {
    saving.value = false
  }
}

async function cancel() {
  if (!current.value) return
  try {
    await ElMessageBox.confirm(`确认取消订单 ${current.value.orderNo}？取消后无法恢复。`, '取消订单', {
      type: 'warning',
      confirmButtonText: '确认取消',
      cancelButtonText: '再想想',
    })
  } catch {
    return  // 用户取消
  }
  cancelling.value = true
  try {
    const r = await api.cancelOrder(current.value.id)
    const updated = r.data || r
    current.value = { ...current.value, ...updated }
    const idx = rows.value.findIndex(x => x.id === current.value.id)
    if (idx >= 0) rows.value[idx] = { ...rows.value[idx], ...updated }
    _origForm = JSON.stringify(form.value)
    dirty.value = false
    ElMessage.success('订单已取消')
  } catch (e) {
    ElMessage.error('取消失败：' + (e.response?.data?.message || e.message))
  } finally {
    cancelling.value = false
  }
}

function maskPhone(p) {
  if (!p) return '—'
  return String(p).replace(/(\d{3})\d{4}(\d{4})/, '$1****$2')
}
function statusType(s) {
  return { CREATED: 'info', PAID: 'success', WAYBILL_CREATED: 'success', WAYBILL_PENDING: 'warning', CANCELLED: 'danger' }[s] || 'info'
}
function statusLabel(s) {
  return { CREATED: '已创建', PAID: '已支付', WAYBILL_CREATED: '已生成运单', WAYBILL_PENDING: '运单待生成', CANCELLED: '已取消' }[s] || s
}
function formatTime(t) {
  if (!t) return ''
  // LocalDateTime 形如 "2026-08-12T11:17:21.743696" → 截到秒
  return String(t).replace('T', ' ').substring(0, 19)
}

/**
 * 供「寄件下单」页调用：下单成功后跳转到本页并自动打开该订单的支付抽屉。
 * 事件名 pay-after-order，detail = { orderNo }
 * ⚠️ App.vue 是用 tab 状态切换而非 vue-router，所以切页要用 goto-orders 事件；
 *    但目标订单往往还没进 rows（load未完成），故这里做一次延迟重试查找。
 */
async function onPayAfterOrder(e) {
  const targetNo = e?.detail?.orderNo
  if (!targetNo) return
  // 等列表加载完成；最多尝试 10 次（约 3 秒）
  for (let i = 0; i < 10; i++) {
    const hit = rows.value.find(x => x.orderNo === targetNo)
    if (hit) {
      openDetail(hit)
      ElMessage.info('订单已创建，请支付运费后进入物流流程')
      return
    }
    await new Promise(r => setTimeout(r, 300))
  }
  ElMessage.warning('订单已创建，请在「我的订单」中打开该订单完成支付')
}

onMounted(() => {
  load()
  window.addEventListener('pay-after-order', onPayAfterOrder)
})
onBeforeUnmount(() => {
  window.removeEventListener('pay-after-order', onPayAfterOrder)
})
</script>

<style scoped>
.orders { padding: 4px; }
.panel {
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  padding: 22px 24px;
  box-shadow: 0 18px 50px rgba(0,0,0,0.3);
}
.panel-head { display: flex; align-items: center; margin-bottom: 18px; }
.panel-title { color: #fff; font-size: 16px; font-weight: 600; letter-spacing: 1px; }
.panel-sub   { color: var(--text-3); font-size: 12px; margin-top: 4px; }
.head-spacer { flex: 1; }

.order-list {
  display: flex; flex-direction: column; gap: 14px;
  transition: opacity .32s ease, filter .32s ease, transform .32s ease;
}
/* 刷新时：整列先淡出 + 轻微模糊 + 微微下沉，形成"内容正在重载"的层次感 */
.order-list.is-loading {
  opacity: .25;
  filter: blur(2.5px);
  transform: translateY(6px) scale(.985);
  pointer-events: none;
}
.order-card {
  padding: 16px 18px;
  background: rgba(8,12,28,0.5);
  border: 1px solid rgba(56,189,248,0.1);
  border-radius: 12px;
  position: relative; overflow: hidden;
  cursor: pointer;
  transition: transform .15s ease, border-color .15s ease, box-shadow .15s ease;
}
.order-card:hover {
  transform: translateY(-1px);
  border-color: rgba(56,189,248,0.4);
  box-shadow: 0 8px 24px rgba(56,189,248,0.15);
}
.order-card::before {
  content: ''; position: absolute; left: 0; top: 0; bottom: 0; width: 3px;
  background: linear-gradient(180deg, var(--accent-1), var(--accent-2));
}
.oc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.oc-no { color: #fff; font-weight: 600; letter-spacing: 1px; }
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; }

.oc-body { display: grid; grid-template-columns: 1.4fr 1fr 1fr; gap: 16px; }
@media (max-width: 760px) { .oc-body { grid-template-columns: 1fr; } }
.oc-col--right { text-align: right; }
.oc-label { font-size: 11px; color: var(--text-3); letter-spacing: 2px; margin-bottom: 4px; text-transform: uppercase; }
.oc-val { color: #fff; font-size: 14px; font-weight: 500; }
.oc-addr { color: var(--text-2); font-size: 12px; margin-top: 3px; word-break: break-all; }

.oc-foot { margin-top: 12px; padding-top: 10px; border-top: 1px dashed rgba(56,189,248,0.12); }
.hint { color: var(--accent-1); font-size: 12px; letter-spacing: 1px; }

/* ---- Drawer ---- */
:deep(.el-drawer) {
  background: linear-gradient(180deg, rgba(15,23,42,0.96), rgba(8,12,28,0.96)) !important;
  color: var(--text-1, #e2e8f0);
}
:deep(.el-drawer__body) { padding: 0 !important; }
.drawer { padding: 18px 20px 24px; display: flex; flex-direction: column; gap: 14px; height: 100%; overflow-y: auto; }
.dr-head { display: flex; align-items: center; gap: 12px; padding-bottom: 12px; border-bottom: 1px solid rgba(56,189,248,0.15); }
.dr-head-info { min-width: 0; }
.dr-title { color: #fff; font-size: 15px; font-weight: 600; letter-spacing: 2px; }
.dr-sub   { color: var(--text-3); font-size: 11px; margin-top: 3px; }
/* 醒目的圆形 X：自带浅色背景 + 边框，悬停变红，绝对找得到 */
.dr-close-btn {
  flex: 0 0 auto;
  width: 36px; height: 36px;
  display: flex; align-items: center; justify-content: center;
  border-radius: 50%;
  background: rgba(56,189,248,0.14);
  border: 1px solid rgba(56,189,248,0.45);
  color: #cbd5e1;
  cursor: pointer;
  margin-left: 4px;
  transition: background .15s ease, border-color .15s ease, color .15s ease, transform .15s ease;
}
.dr-close-btn:hover,
.dr-close-btn:focus-visible {
  background: rgba(239,68,68,0.18);
  border-color: rgba(239,68,68,0.6);
  color: #fecaca;
  transform: scale(1.08);
  outline: none;
}
.dr-close-btn:active { transform: scale(0.95); }
.dr-close-x { font-size: 22px; line-height: 1; font-weight: 300; }

.dr-card {
  background: rgba(8,12,28,0.55);
  border: 1px solid rgba(56,189,248,0.12);
  border-radius: 12px;
  padding: 14px 16px;
}
.dr-card-title {
  color: #fff; font-size: 13px; font-weight: 600; letter-spacing: 2px;
  margin-bottom: 10px; padding-left: 8px;
  border-left: 3px solid;
  border-image: linear-gradient(180deg, var(--accent-1), var(--accent-2)) 1;
}
.hint-inline { color: var(--text-3); font-size: 11px; font-weight: normal; letter-spacing: 1px; margin-left: 4px; }

/* ── 支付与退款 ── */
.pay-state {
  display: flex; align-items: center; gap: 12px;
  padding: 12px 14px; border-radius: 10px; margin-bottom: 12px;
  background: rgba(15,23,42,0.55);
  border: 1px solid rgba(56,189,248,0.14);
}
.ps-icon { font-size: 24px; line-height: 1; }
.ps-text { flex: 1; min-width: 0; }
.ps-main { color: #fff; font-size: 14px; font-weight: 600; }
.ps-sub { color: var(--text-3); font-size: 11.5px; margin-top: 3px; word-break: break-all; }
.ps-sub b { color: var(--accent-1); }
.mono { font-family: "Cascadia Code", "JetBrains Mono", Menlo, monospace; }

.ps-paid    { border-color: rgba(34,197,94,0.4);  background: rgba(34,197,94,0.08); }
.ps-paid .ps-main { color: #86efac; }
.ps-refunded{ border-color: rgba(148,163,184,0.35); background: rgba(148,163,184,0.08); }
.ps-refunded .ps-main { color: #cbd5e1; }
.ps-pending { border-color: rgba(250,204,21,0.4); background: rgba(250,204,21,0.08); }
.ps-pending .ps-main { color: #fde68a; }
/* 退款审核中：橙色警示（区别于已退款的灰、已支付的绿） */
.ps-refunding { border-color: rgba(251,146,60,0.45); background: rgba(251,146,60,0.10); }
.ps-refunding .ps-main { color: #fdba74; }
.ps-none    { border-color: rgba(56,189,248,0.28); background: rgba(56,189,248,0.06); }
.ps-none .ps-main { color: var(--accent-1); }

/* 退款分流提示 */
.warn-text { color: #fdba74; font-weight: 600; }
.review-pending { display: flex; gap: 10px; align-items: flex-start; }
.review-pending .rp-icon { font-size: 18px; line-height: 1.3; flex-shrink: 0; }
.review-pending .rp-sub   { color: var(--text-3); font-size: 12px; margin-top: 4px; line-height: 1.6; }

.pay-label { color: var(--text-3); font-size: 11px; letter-spacing: 1px; margin-bottom: 8px; }
/* 只剩一种支付方式 → 单列铺满 */
.pay-channels { display: grid; grid-template-columns: 1fr; gap: 8px; margin-bottom: 12px; }
.pay-channel {
  display: flex; align-items: center; gap: 8px;
  padding: 10px 12px; border-radius: 10px; cursor: pointer;
  background: rgba(15,23,42,0.55);
  border: 1px solid rgba(56,189,248,0.14);
  transition: border-color .2s ease, background .2s ease, transform .12s ease;
  position: relative;
}
.pay-channel:hover { border-color: rgba(56,189,248,0.4); transform: translateY(-1px); }
.pay-channel.on { border-color: var(--accent-1); background: rgba(56,189,248,0.12); }
.pc-icon { font-size: 16px; }
.pc-name { color: var(--text-2); font-size: 13px; }
.pay-channel.on .pc-name { color: #fff; font-weight: 500; }
.pc-check { position: absolute; right: 10px; color: var(--accent-1); font-weight: 700; }

.pay-hint { color: var(--text-3); font-size: 12.5px; line-height: 1.6; margin-bottom: 10px; }

.dr-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px 16px; }
.dr-cell--full { grid-column: 1 / -1; }
.dr-cell .dr-label { font-size: 11px; color: var(--text-3); letter-spacing: 1px; margin-bottom: 4px; }
.dr-cell .dr-val   { color: #fff; font-size: 13px; line-height: 1.5; }

.dr-form { display: flex; flex-direction: column; gap: 10px; }
.dr-row  { display: grid; grid-template-columns: 60px 1fr; align-items: start; gap: 10px; }
.dr-row .dr-label { font-size: 11px; color: var(--text-3); letter-spacing: 1px; padding-top: 6px; }
:deep(.dr-row .el-input__wrapper) {
  background: rgba(15,23,42,0.6) !important;
  box-shadow: 0 0 0 1px rgba(56,189,248,0.18) inset !important;
}

.dr-actions { display: flex; flex-direction: column; gap: 8px; }
.dr-actions .danger-btn {
  width: 100%;
  background: transparent !important;
  border: 1px solid rgba(239,68,68,0.45) !important;
  color: #fca5a5 !important;
  font-weight: 600; letter-spacing: 2px;
}
.dr-actions .danger-btn:hover {
  background: rgba(239,68,68,0.12) !important;
  border-color: rgba(239,68,68,0.7) !important;
}
/* 兜底关闭按钮：永远在最底部，必然能找到 */
.dr-actions .close-btn {
  width: 100%;
  background: transparent !important;
  border: 1px solid rgba(148,163,184,0.35) !important;
  color: var(--text-2, #cbd5e1) !important;
  font-weight: 500; letter-spacing: 2px;
  margin-top: 4px;
}
.dr-actions .close-btn:hover {
  background: rgba(148,163,184,0.10) !important;
  border-color: rgba(148,163,184,0.55) !important;
  color: #fff !important;
}
.dr-locked {
  text-align: center; color: var(--text-3); font-size: 12px;
  padding: 10px; border: 1px dashed rgba(56,189,248,0.18); border-radius: 8px;
}

.empty-track { color: var(--text-3); font-size: 12px; padding: 10px 4px; text-align: center; }
.track-timeline { padding-left: 4px; }
.track-node { position: relative; padding-left: 22px; padding-bottom: 14px; }
.track-dot {
  position: absolute; left: 4px; top: 4px;
  width: 10px; height: 10px; border-radius: 50%;
  background: rgba(56,189,248,0.4); border: 2px solid rgba(56,189,248,0.7);
}
.track-node.first .track-dot {
  background: linear-gradient(135deg, var(--accent-1), var(--accent-2));
  box-shadow: 0 0 8px rgba(56,189,248,0.6);
}
.track-line {
  position: absolute; left: 8px; top: 16px; bottom: -2px;
  width: 2px; background: rgba(56,189,248,0.2);
}
.track-desc { color: #fff; font-size: 13px; line-height: 1.5; }
.track-time { color: var(--text-3); font-size: 11px; margin-top: 2px; }
</style>