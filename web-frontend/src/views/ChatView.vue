<template>
  <div class="chat">
    <!-- 左侧：会话历史 -->
    <aside class="side">
      <div class="side-head">
        <div class="side-title">会话历史</div>
        <el-button class="new-btn" size="small" @click="newChat" :loading="creating">
          ＋ 新会话
        </el-button>
      </div>
      <div class="sess-list">
        <div v-for="s in sessions" :key="s.id"
             :class="['sess', { active: s.id === currentId }]"
             @click="selectSession(s.id)">
          <div class="sess-main">
            <div class="sess-title">{{ s.title || '新会话' }}</div>
            <div class="sess-sub">{{ s.lastMessage || '暂无消息' }}</div>
          </div>
          <el-icon class="sess-del" @click.stop="delSession(s.id)">
            <svg viewBox="0 0 1024 1024" width="14" height="14"><path fill="currentColor" d="M360 192h-72v-32a40 40 0 0 1 40-40h368a40 40 0 0 1 40 40v32h-72l40 48v560a40 40 0 0 1-40 40H360a40 40 0 0 1-40-40V240l40-48z m64 64v512h176V256H424z"/></svg>
          </el-icon>
        </div>
        <el-empty v-if="!sessions.length" description="还没有会话" :image-size="60" />
      </div>
      <el-button class="tf-side-btn" size="small" @click="openTransfer">
        👩‍💼 转人工客服
      </el-button>
    </aside>

    <!-- 右侧：对话区 -->
    <div class="main">
      <div class="chat-head">
        <div class="dot" />
        <div>
          <div class="title">AI 智能客服</div>
          <div class="sub">基于通义千问 · 支持查件 / 寄递咨询 / 异常处理</div>
        </div>
        <div class="head-spacer" />
        <!-- 工单状态条：原一级菜单「我的工单」收进这里。
             有进行中工单才显示，没工单时不占视觉空间。 -->
        <div v-if="tkOpenCount > 0" class="tk-bar" @click="openTickets()">
          <span class="tk-bar__ico">🎫</span>
          <span class="tk-bar__txt">{{ tkOpenCount }} 个工单{{ tkTopTicket ? ' · ' + tkTopTicket : '' }}</span>
          <span class="tk-bar__go">查看 ›</span>
        </div>
        <el-tag effect="dark" type="success" round size="small">在线</el-tag>
      </div>

      <div class="messages" ref="box">
        <!-- 新用户 / session 为空时直接显示欢迎语，避免右侧主区一片空白让人以为"闪退" -->
        <div v-if="!msgs.length" class="msg ai msg--empty">
          <div class="avatar ai">🤖</div>
          <div class="bubble">{{ GREETING }}</div>
        </div>
        <div v-for="(m, i) in msgs" :key="i" :class="['msg', m.role]">
          <div class="avatar" :class="m.role === 'ai' ? 'ai' : 'me'">
            {{ m.role === 'ai' ? '🤖' : '👤' }}
          </div>
          <div class="bubble">
            <!-- AI 回复首 token 到达前（TTFT 等待期）显示「正在思考」动画，避免看起来像卡死 -->
            <div v-if="m.role === 'ai' && !m.text && streaming" class="typing">
              <span></span><span></span><span></span>
            </div>
            <span v-for="(p, pi) in splitTickets(m.text)" :key="pi"
                  :class="p.ticketId ? 'tk-link' : ''"
                  :data-ticket-id="p.ticketId || null"
                  @click="p.ticketId && onAiTextClick($event)">{{ p.text }}</span>
          </div>
        </div>

        <!-- AI 代下单：信息确认卡（缺字段显示补全框，齐了可确认下单） -->
        <div v-if="orderCard" class="msg ai">
          <div class="avatar ai">🤖</div>
          <div class="order-card">
            <div class="oc-head">
              <span class="oc-title">📦 寄件信息确认</span>
              <span v-if="orderCard.ready" class="oc-badge ok">信息齐全</span>
              <span v-else class="oc-badge">还差 {{ orderCard.missing.length }} 项</span>
              <span v-if="orderCard.draft.urgent" class="oc-badge" style="background:#f43f5e;color:#fff">加急</span>
            </div>

            <div class="oc-rows">
              <div class="oc-row">
                <span class="oc-k">收件人</span>
                <el-input v-if="orderCard.missingKeys.includes('receiverName')"
                          v-model="form.receiverName" size="small" placeholder="请输入收件人姓名"
                          class="oc-input" @keyup.enter="submitSupplement" />
                <span v-else class="oc-v">{{ orderCard.draft.receiverName }}</span>
              </div>
              <div class="oc-row">
                <span class="oc-k">手机号</span>
                <el-input v-if="orderCard.missingKeys.includes('receiverPhone')"
                          v-model="form.receiverPhone" size="small" placeholder="1 开头 11 位"
                          class="oc-input" @keyup.enter="submitSupplement" />
                <span v-else class="oc-v">{{ orderCard.draft.receiverPhone }}</span>
              </div>
              <div class="oc-row">
                <span class="oc-k">地址</span>
                <el-input v-if="orderCard.missingKeys.includes('receiverAddr')"
                          v-model="form.receiverAddr" size="small" placeholder="省市区 + 详细地址"
                          class="oc-input" @keyup.enter="submitSupplement" />
                <span v-else class="oc-v">{{ orderCard.draft.receiverAddr }}</span>
              </div>
              <div class="oc-row">
                <span class="oc-k">重量</span>
                <el-input v-if="orderCard.missingKeys.includes('weight')"
                          v-model="form.weight" size="small" placeholder="如 2 或 2.5，单位 kg"
                          class="oc-input" @keyup.enter="submitSupplement" />
                <span v-else class="oc-v">{{ orderCard.draft.weight }} kg</span>
              </div>
              <div v-if="orderCard.draft.goodsDesc" class="oc-row">
                <span class="oc-k">物品</span><span class="oc-v">{{ orderCard.draft.goodsDesc }}</span>
              </div>
              <div v-if="orderCard.draft.senderName" class="oc-row">
                <span class="oc-k">寄件人</span><span class="oc-v">{{ orderCard.draft.senderName }}</span>
              </div>
              <div v-if="orderCard.draft.urgent" class="oc-row">
                <span class="oc-k">加急</span><span class="oc-v" style="color:#f43f5e;font-weight:600">🚀 加急件（优先处理）</span>
              </div>
              <div v-if="orderCard.draft.remark" class="oc-row">
                <span class="oc-k">备注</span><span class="oc-v">{{ orderCard.draft.remark }}</span>
              </div>
            </div>

            <div v-if="orderCard.ready" class="oc-fee">
              <span>预估运费</span><b class="oc-amount">¥{{ orderCard.fee }}</b>
            </div>
            <div v-if="orderCard.warning" class="oc-warn">{{ orderCard.warning }}</div>

            <div class="oc-actions">
              <template v-if="!orderCard.ready">
                <el-button size="small" :disabled="orderBusy" @click="closeOrderCard(true)">取消</el-button>
                <el-button size="small" class="send-btn"
                           :loading="orderBusy" @click="submitSupplement">补全信息</el-button>
              </template>
              <template v-else>
                <el-button size="small" :disabled="orderBusy" @click="closeOrderCard(true)">放弃</el-button>
                <el-button size="small" class="send-btn" :loading="orderBusy" @click="confirmOrder">
                  确认下单并支付
                </el-button>
              </template>
            </div>
          </div>
        </div>

        <!-- AI 代退款：退款确认卡（三种形态：可自助 / 转审核 / 转人工） -->
        <div v-if="refundCard" class="msg ai">
          <div class="avatar ai">🤖</div>
          <div class="refund-card" :class="'mode-' + (refundCard.plan?.mode || 'none')">
            <div class="rf-head">
              <span class="rf-title">💰 退款申请</span>
              <span class="rf-badge" :class="rfModeClass">{{ rfModeText }}</span>
            </div>

            <div class="rf-rows">
              <div class="rf-row">
                <span class="rf-k">订单号</span><span class="rf-v mono">{{ refundCard.order?.orderNo }}</span>
              </div>
              <div class="rf-row">
                <span class="rf-k">运单号</span><span class="rf-v mono">{{ refundCard.order?.expressNo || '生成中' }}</span>
              </div>
              <div class="rf-row">
                <span class="rf-k">收件人</span><span class="rf-v">{{ refundCard.order?.receiverName || '-' }}</span>
              </div>
              <div class="rf-row">
                <span class="rf-k">退款金额</span>
                <span class="rf-v rf-amount">¥{{ refundCard.payment?.amount }}</span>
              </div>
              <div class="rf-row">
                <span class="rf-k">退款原因</span>
                <el-input v-model="refundReason" size="small" class="rf-input"
                          placeholder="可选，如：地址写错了" />
              </div>
            </div>

            <div v-if="refundCard.plan?.hint" class="rf-hint">{{ refundCard.plan.hint }}</div>
            <div v-if="refundCard.plan?.mode === 'manual'" class="rf-warn">
              金额超过 AI 处理上限 ¥{{ refundCard.plan.limit }}，提交后会自动转人工客服核实处理。
            </div>

            <div class="rf-actions">
              <el-button size="small" :disabled="refundBusy" @click="closeRefundCard(true)">取消</el-button>
              <el-button v-if="refundCard.plan?.mode === 'manual'" size="small" class="send-btn"
                         :loading="refundBusy" @click="doRefundConfirm">
                转人工处理
              </el-button>
              <el-button v-else size="small" class="send-btn"
                         :loading="refundBusy" @click="doRefundConfirm">
                {{ refundCard.plan?.needAudit ? '提交退款申请' : '确认退款' }}
              </el-button>
            </div>
          </div>
        </div>

        <!-- 可退款订单选择列表（用户说「我要退款」但没给订单号） -->
        <div v-if="refundCandidates.length" class="msg ai">
          <div class="avatar ai">🤖</div>
          <div class="refund-card">
            <div class="rf-head"><span class="rf-title">💰 请选择要退款的订单</span></div>
            <div class="rf-cands">
              <div v-for="c in refundCandidates" :key="c.orderNo"
                   class="rf-cand" @click="pickRefundOrder(c.orderNo)">
                <div class="rf-cand-main">
                  <span class="mono">{{ c.orderNo }}</span>
                  <span v-if="c.expressNo" class="rf-cand-exp mono">运单 {{ c.expressNo }}</span>
                </div>
                <span class="rf-cand-amount">¥{{ c.amount }}</span>
              </div>
            </div>
          </div>
        </div>

      <!-- ① 异常件自动诊断 -->
      <div v-if="diagnoseCard" class="msg ai">
        <div class="avatar ai">🤖</div>
        <div class="diag-card" :class="{ exc: diagnoseCard.is_exception }">
          <div class="dg-head">
            <span class="dg-title">🩺 异常件诊断</span>
            <span v-if="diagnoseCard.is_exception" class="dg-badge">⚠️ {{ diagnoseCard.exceptionLabel }}</span>
            <span v-else class="dg-badge ok">状态正常</span>
          </div>
          <div class="dg-body">
            <div class="dg-row"><span class="dg-k">运单号</span><span class="dg-v mono">{{ diagnoseCard.expressNo }}</span></div>
            <div class="dg-row"><span class="dg-k">当前状态</span><span class="dg-v">{{ diagnoseCard.status }}</span></div>
            <div v-if="diagnoseCard.is_exception" class="dg-row"><span class="dg-k">详情</span><span class="dg-v">{{ diagnoseCard.detail }}</span></div>
            <div v-if="diagnoseCard.is_exception" class="dg-advice">
              <div class="dg-advice-h">处理建议</div>
              <div class="dg-advice-b">{{ diagnoseCard.advice }}</div>
            </div>
          </div>
          <div class="dg-actions">
            <el-button size="small" @click="diagnoseCard = null">知道了</el-button>
            <el-button v-if="diagnoseCard.is_exception" size="small" class="send-btn" @click="openTransfer">转人工处理</el-button>
          </div>
        </div>
      </div>

      <!-- ② 智能改址改收件人 -->
      <div v-if="updateCard && updateCard.ok" class="msg ai">
        <div class="avatar ai">🤖</div>
        <div class="upd-card">
          <div class="up-head">
            <span class="up-title">✏️ 收件信息修改预览</span>
            <span class="up-badge mono">{{ updateCard.preview.orderNo }}</span>
          </div>
          <div class="up-rows">
            <div class="up-row">
              <span class="up-k">收件人</span>
              <span class="up-cur">{{ updateCard.preview.current.receiverName }}</span>
              <span class="up-arrow">→</span>
              <span class="up-next" :class="{ chg: updateCard.preview.changed.receiverName }">{{ updateCard.preview.next.receiverName }}</span>
            </div>
            <div class="up-row">
              <span class="up-k">电话</span>
              <span class="up-cur">{{ updateCard.preview.current.receiverPhone }}</span>
              <span class="up-arrow">→</span>
              <span class="up-next" :class="{ chg: updateCard.preview.changed.receiverPhone }">{{ updateCard.preview.next.receiverPhone }}</span>
            </div>
            <div class="up-row">
              <span class="up-k">地址</span>
              <span class="up-cur">{{ updateCard.preview.current.receiverAddr }}</span>
              <span class="up-arrow">→</span>
              <span class="up-next" :class="{ chg: updateCard.preview.changed.receiverAddr }">{{ updateCard.preview.next.receiverAddr }}</span>
            </div>
          </div>
          <div class="up-actions">
            <el-button size="small" :disabled="updateBusy" @click="updateCard = null">取消</el-button>
            <el-button size="small" class="send-btn" :loading="updateBusy" @click="confirmUpdate">确认修改</el-button>
          </div>
        </div>
      </div>

      <!-- ③ 运费/时效预估比价 -->
      <div v-if="quoteCard && quoteCard.ok" class="msg ai">
        <div class="avatar ai">🤖</div>
        <div class="quote-card">
          <div class="qc-head">
            <span class="qc-title">📐 运费 / 时效比价</span>
            <span class="qc-weight">{{ quoteCard.weight }} kg</span>
          </div>
          <div class="qc-tiers">
            <div class="qc-tier" :class="{ rec: quoteCard.recommend === 'normal' }">
              <div class="qc-tier-h">普通件</div>
              <div class="qc-fee">¥{{ quoteCard.normal.fee }}</div>
              <div class="qc-eta">{{ quoteCard.normal.eta }}</div>
              <div v-if="quoteCard.recommend === 'normal'" class="qc-rec-tag">推荐</div>
            </div>
            <div class="qc-tier urgent" :class="{ rec: quoteCard.recommend === 'urgent' }">
              <div class="qc-tier-h">加急件</div>
              <div class="qc-fee">¥{{ quoteCard.urgent.fee }}</div>
              <div class="qc-eta">{{ quoteCard.urgent.eta }}</div>
              <div v-if="quoteCard.recommend === 'urgent'" class="qc-rec-tag">推荐</div>
            </div>
          </div>
          <div class="qc-actions">
            <el-button size="small" @click="quoteCard = null">知道了</el-button>
          </div>
        </div>
      </div>

      <!-- ④ 超时主动催单提醒 -->
      <div v-if="chaseCard && chaseCard.ok && chaseCard.orders.length" class="msg ai">
        <div class="avatar ai">🤖</div>
        <div class="chase-card">
          <div class="ch-head">
            <span class="ch-title">⏰ 在途订单 / 催单</span>
            <span v-if="chaseCard.overdue.length" class="ch-badge">{{ chaseCard.overdue.length }} 笔超时</span>
          </div>
          <div class="ch-rows">
            <div v-for="o in chaseCard.orders" :key="o.orderNo" class="ch-row" :class="{ od: o.overdue }">
              <div class="ch-main">
                <span class="mono">{{ o.orderNo }}</span>
                <span class="ch-exp mono">运单 {{ o.expressNo || '-' }}</span>
                <span class="ch-rec">{{ o.receiverName }}</span>
              </div>
              <div class="ch-meta">
                <span :class="o.overdue ? 'ch-tag od' : 'ch-tag'">
                  {{ o.overdue ? '已超时' : '运输中' }} {{ o.days }}天 / 期望{{ o.expect }}天
                </span>
              </div>
            </div>
          </div>
          <div class="ch-actions">
            <el-button size="small" @click="chaseCard = null">知道了</el-button>
            <el-button v-if="chaseCard.overdue.length" size="small" class="send-btn" @click="openTransfer">转人工跟进</el-button>
          </div>
        </div>
      </div>

      </div>

      <div class="input">
        <el-input class="chat-input" v-model="text" placeholder="快递到哪了、帮我寄个快递给张三、支持哪些公司…"
                  size="large" :disabled="creating" @keyup.enter="send" />
        <el-button v-if="!streaming" class="send-btn" size="large" :loading="creating" @click="send">发 送</el-button>
        <el-button v-else class="stop-btn" size="large" @click="stop">■ 停止</el-button>
      </div>
    </div>

    <!-- 转人工：提交工单 -->
    <el-dialog v-model="transferOpen" title="转人工客服" width="460px" :close-on-click-modal="false">
      <div class="tf-form">
        <div class="tf-row">
          <div class="tf-label">问题类型</div>
          <el-select v-model="tf.type" size="small" class="tf-input" placeholder="请选择">
            <el-option label="咨询" value="CONSULT" />
            <el-option label="投诉" value="COMPLAINT" />
            <el-option label="异常" value="EXCEPTION" />
            <el-option label="其他" value="OTHER" />
          </el-select>
        </div>
        <div class="tf-row">
          <div class="tf-label">标题</div>
          <el-input v-model="tf.title" size="small" class="tf-input" placeholder="一句话概括您的问题" maxlength="50" />
        </div>
        <div class="tf-row">
          <div class="tf-label">问题描述</div>
          <el-input v-model="tf.content" size="small" type="textarea" :rows="3" class="tf-input"
                    placeholder="请详细描述您遇到的问题" maxlength="500" />
        </div>
        <div class="tf-row">
          <div class="tf-label">关联订单</div>
          <el-input v-model="tf.orderNo" size="small" class="tf-input" placeholder="可选，如 SF1234567890" />
        </div>
      </div>
      <template #footer>
        <el-button size="small" @click="transferOpen = false">取消</el-button>
        <el-button class="send-btn" size="small" :loading="tfLoading" @click="submitTransfer">提交工单</el-button>
      </template>
    </el-dialog>

    <!-- AI 下单成功后：弹出支付运费 -->
    <el-dialog v-model="payOpen" title="支付运费" width="420px"
               class="pay-dialog" :close-on-click-modal="false">
      <div v-if="createdOrder" class="pay-box">
        <div class="ps-row"><span>订单号</span><b class="mono ps-no">{{ createdOrder.orderNo }}</b></div>
        <div class="ps-row"><span>运单号</span><b class="mono ps-no">{{ createdOrder.expressNo || '生成中' }}</b></div>
        <div class="ps-amount-card">
          <span class="lbl">应付运费</span>
          <b class="pay-amount">¥{{ createdOrder.fee }}</b>
        </div>
      </div>
      <template #footer>
        <el-button size="small" :disabled="paying" @click="payOpen = false">稍后支付</el-button>
        <el-button size="small" class="send-btn" :loading="paying" @click="doPay">立即支付 ¥{{ createdOrder?.fee || 0 }}</el-button>
      </template>
    </el-dialog>
  </div>

  <!-- 我的工单抽屉：原一级菜单「我的工单」已收进 AI 客服页 -->
  <TicketDrawer v-model="ticketDrawer" :focus-id="ticketFocusId" ref="ticketDrawerRef" />
</template>

<script setup>
import { ref, reactive, computed, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { api, chatStream } from '../api'
import TicketDrawer from './TicketDrawer.vue'

// 退款关键词（含"退运费/退钱/申请退"等），命中就拉退款方案
const REFUND_RE = /退款|退钱|退运费|退单|申请退|我要退|想退|退件|退费/
// 订单号 ORD-xxx
const ORDER_NO_RE = /ORD[-_]?[A-Za-z0-9-]{4,40}/
// 运单号 SF/YTO/ZTO/STO/YD/JD/EMS + 数字
const EXPRESS_NO_RE = /(?:SF|YTO|ZTO|STO|YD|JD|EMS)\d{8,}/
// ── 新功能关键词（与 ai-service detect_intent 对齐）──
const DIAGNOSE_RE = /异常|诊断|出问题|为什么还没|为啥还没|卡住|什么情况|怎么回事/
const UPDATE_RE = /改地址|改收件人|收件人改成|地址改成|改一下地址|修改地址|改电话|改手机号|改寄到|改一下收件人/
const QUOTE_RE = /运费|多少钱|价格|时效|几天到|多久到|比价|报价|估价|邮费|快递费|收费|资费/
const CHASE_RE = /催单|催一下|帮我催|怎么还没到|为啥还没到|还没到|超时|尽快送到|加急催|催快递/


const text = ref('')
const msgs = ref([])
const box = ref(null)
const streaming = ref(false)
const currentId = ref(null)
const sessions = ref([])
const creating = ref(false)
let controller = null

const GREETING = '您好，我是物流 AI 客服，可以帮您查快递、解答寄递问题、处理异常件～'

function scroll() {
  nextTick().then(() => { if (box.value) box.value.scrollTop = box.value.scrollHeight })
}

// ── 会话管理 ──
// 修复 #闪退：listSessions 失败或为空时，不要立即 newChat（避免在新用户 / token 抖动时
// 触发 401 → axios 拦截器 dispatch auth:logout → App.vue logout() → 又 401 死循环）。
// 改成：默认显示欢迎语，等用户真正点发送时再按需 createSession。
async function loadSessions() {
  try {
    const arr = await api.listSessions()
    sessions.value = Array.isArray(arr) ? arr : []
  } catch (_) { sessions.value = [] }
  if (!currentId.value && sessions.value.length) {
    await selectSession(sessions.value[0].id)
  } else if (!currentId.value) {
    // 没有历史会话也不自动建：让 send() 时按需建，避免新用户一进页面就吃 401
    msgs.value = [{ role: 'ai', text: GREETING }]
  }
}

async function ensureSession() {
  if (currentId.value) return currentId.value
  creating.value = true
  try {
    const s = await api.createSession()
    sessions.value.unshift({ id: s.id, title: s.title || '新会话', messageCount: 0, lastMessage: '' })
    currentId.value = s.id
    return s.id
  } catch (e) {
    ElMessage.error('创建会话失败：' + (e.response?.data?.message || e.message))
    return null
  } finally {
    creating.value = false
  }
}

async function newChat() {
  // 新建会话前：清空当前未完成的下单草稿，防止上一会话的卡片遗留
  closeOrderCard()
  creating.value = true
  try {
    const s = await api.createSession()
    sessions.value.unshift({ id: s.id, title: s.title || '新会话', messageCount: 0, lastMessage: '' })
    await selectSession(s.id)
  } catch (e) {
    ElMessage.error('创建会话失败：' + (e.response?.data?.message || e.message))
  } finally {
    creating.value = false
  }
}

async function selectSession(id) {
  // 切走前：若当前会话还有未完成的下单草稿，通知后端清空，避免遗留到新会话
  closeOrderCard()
  currentId.value = id
  // 切换会话时清掉订单/退款卡，避免上一单的确认卡留在新会话里
  orderCard.value = null
  refundCard.value = null
  refundCandidates.value = []
  // 新功能卡片同样清掉
  diagnoseCard.value = null
  updateCard.value = null
  quoteCard.value = null
  chaseCard.value = null
  try {
    const data = await api.getSession(id)
    const list = (data.messages || []).map((m) => ({ role: m.role, text: m.text }))
    msgs.value = list.length ? list : [{ role: 'ai', text: GREETING }]
  } catch (e) {
    msgs.value = [{ role: 'ai', text: GREETING }]
  }
  scroll()
}

async function delSession(id) {
  try { await api.deleteSession(id) } catch (_) {}
  sessions.value = sessions.value.filter((s) => s.id !== id)
  if (currentId.value === id) {
    if (sessions.value.length) await selectSession(sessions.value[0].id)
    else { currentId.value = null; msgs.value = []; await newChat() }
  }
}

async function refreshSessions() {
  try {
    const arr = await api.listSessions()
    sessions.value = Array.isArray(arr) ? arr : []
  } catch (_) {}
}

// ── 发送（SSE 流式）──
// 支付弹窗延迟弹出：order_created 事件可能在流中先于 done 到达，
// 若收到即弹窗会遮挡还在输出的 AI 回复。先记住订单，流结束后再弹。
let pendingPayShow = false
function maybeShowPay() {
  if (!pendingPayShow) return
  pendingPayShow = false
  // 延迟短暂时间，让用户先看清已完整生成的 AI 回复，再弹出支付窗
  setTimeout(() => { payOpen.value = true }, 600)
}

async function send() {
  const t = text.value.trim()
  if (!t || streaming.value) return
  // 首次发送前若没有会话，按需建一个（解决新用户"点发送没反应"问题）
  const sid = await ensureSession()
  if (!sid) return
  lastOrderSessionId.value = sid
  msgs.value.push({ role: 'user', text: t })
  const idx = msgs.value.length
  msgs.value.push({ role: 'ai', text: '' })
  text.value = ''
  streaming.value = true
  scroll()

  // 后端路由的权威意图（SSE type:"intent" 事件）：退款卡等结构化卡片以此为准，
  // 前端 REFUND_RE 仅作为旧后端兼容的兜底
  let aiIntent = null
  controller = chatStream(t, sid, {
    onToken: (tok) => { msgs.value[idx].text += tok; scroll() },
    onIntent: (i) => { aiIntent = i },
    // AI 在流式回复中直接创建了真实订单 → 只先记录，待流结束后再弹支付窗
    onOrderCreated: (o) => {
      createdOrder.value = {
        orderNo: o.orderNo,
        expressNo: o.expressNo || '',
        fee: o.fee,
      }
      pendingPayShow = true
      scroll()
    },
    onDone: () => {
      streaming.value = false; controller = null; refreshSessions()
      // AI 回复完成后同步确认卡：
      //  · 下单草稿有内容 → 渲染下单卡
      //  · 这句提到退款 → 拉退款方案渲染退款卡/候选列表
      syncOrderCard(sid)
      if (aiIntent === 'refund' || REFUND_RE.test(t)) {
        const ord = (t.match(ORDER_NO_RE) || [])[0] || ''
        const exp = (t.match(EXPRESS_NO_RE) || [])[0] || ''
        // 都没有就让后端返回 candidates（前端显示可点选列表）
        loadRefundPlan(ord, t, sid, exp)
      }
      // ── 新功能：按关键词拉取对应结构化卡片 ──
      if (DIAGNOSE_RE.test(t)) loadDiagnose(t, sid)
      if (UPDATE_RE.test(t)) loadUpdatePreview(t, sid)
      if (QUOTE_RE.test(t)) loadQuote(t, sid)
      if (CHASE_RE.test(t)) loadChase(t, sid)
      // AI 可能在本轮自动转人工建了单（转人工/赔付/投诉类意图），
      // 回复里会带「工单 #N」，据此刷新顶部工单状态条。
      if (/工单\s*#\s*\d+/.test(msgs.value[idx]?.text || '')) loadTicketBadge()
      // 流结束、回复已完整显示 → 此时才允许弹出支付窗
      maybeShowPay()
    },
    onError: (e) => {
      msgs.value[idx].text += '\n⚠️ ' + (e.message || e)
      streaming.value = false; controller = null; refreshSessions()
      // 流式失败也要同步卡片：草稿可能已由后端写入，只是这轮回复没送达
      syncOrderCard(sid)
      // 异常结束同样视为"回复已结束"，订单若已创建仍需引导支付
      maybeShowPay()
    },
    onAbort: () => {
      streaming.value = false; controller = null
      // 用户主动停止生成：回复已定格，订单若已创建同样补弹支付窗
      maybeShowPay()
    }
  })
}

function stop() {
  if (controller) controller.abort()
}

// ── AI 代下单 ──
// 流程：用户对话 →后端抽取槽位 → 缺什么显示补全框 → 齐了报价 → 确认下单 → 弹支付
const orderCard = ref(null)   // { draft, missing, missingKeys, fee, ready }
const orderBusy = ref(false)
const form = reactive({ receiverName: '', receiverPhone: '', receiverAddr: '', weight: '' })
// 记住当前下单/退款会话，供退款卡按钮回传 session_id
const lastOrderSessionId = ref(null)

const payOpen = ref(false)
const paying = ref(false)
const createdOrder = ref(null) // { orderNo, expressNo, fee }

/** 拉取并刷新确认卡（下单卡 + 退款卡一起同步） */
async function syncOrderCard(sessionId) {
  try {
    const r = await api.orderParse('', sessionId)
    applyOrderCard(r, sessionId)
  } catch (e) {
    //静默失败会让人以为功能坏了，这里给个明确提示
    orderCard.value = null
    console.warn('[orderCard] sync failed', e)
  }
}

// ── AI 代退款 ──
// AI 只做「收集信息 + 判定资格 + 引导确认」，真正提交必须用户点确认卡按钮。
// 三种形态：
//   self_service → 小额且未揽收 → 直接退
//   audit       → 已揽收 → 提交后进审核队列
//   manual      → 金额 > ¥50 → 自动转人工工单
const refundCard = ref(null)      // { order, payment, plan }
const refundCandidates = ref([])  // 待选订单列表
const refundBusy = ref(false)
const refundReason = ref('')

// ── 新功能卡片 ──
const diagnoseCard = ref(null)    // ① 异常件诊断结果
const updateCard = ref(null)      // ② 改址改收件人预览
const updateBusy = ref(false)
const quoteCard = ref(null)       // ③ 运费/时效比价
const chaseCard = ref(null)       // ④ 超时催单列表

const rfModeText = computed(() => {
  const m = refundCard.value?.plan?.mode
  if (m === 'self_service') return '可自助退款'
  if (m === 'audit') return '需管理员审核'
  if (m === 'manual') return '转人工处理'
  return ''
})
const rfModeClass = computed(() => 'm-' + (refundCard.value?.plan?.mode || 'none'))

/** 问后端要退款方案，据结果显示确认卡或候选列表 */
async function loadRefundPlan(orderNo, message, sessionId, expressNo = '') {
  try {
    const r = await api.refundPrepare(orderNo || '', message || '', sessionId, expressNo || '')
    const p = r && r.data !== undefined && r.code !== undefined ? r.data : r
    if (!p) return
    // 判断顺序：先看 candidates（无可退/需用户选），再看 plan（具体方案）。
    // ⚠️ 不能只判 plan 是否为空 —— 后端在 ok=false 时 plan 一定是 {},
    //    若先判 plan 会把「有候选列表」的正常场景误判成「什么都不显示」。
    if (p.ok === false) {
      // 后端明确报错（如订单找不到）→ 不显示卡片，只由 AI 文字说明
      refundCard.value = null
      refundCandidates.value = []
      return
    }
    if (p.candidates && p.candidates.length) {
      refundCard.value = null
      refundCandidates.value = p.candidates
    } else if (p.plan && Object.keys(p.plan).length) {
      refundCandidates.value = []
      refundCard.value = p
      refundReason.value = ''
    } else {
      refundCard.value = null
      refundCandidates.value = []
    }
    scroll()
  } catch (e) {
    ElMessage.error('退款查询失败：' + (e.response?.data?.message || e.message))
  }
}

/** 用户点了某个候选订单 */
function pickRefundOrder(orderNo) {
  // ⚠️ lastOrderSessionId 是 ref，必须取 .value；漏掉会把 Ref 对象当 session_id
  // 发给后端，FastAPI 校验失败返回 422。
  const sid = lastOrderSessionId.value || currentId.value || 'default'
  loadRefundPlan(orderNo, refundReason.value, sid)
}

/** 确认退款（真正提交） */
async function doRefundConfirm() {
  if (!refundCard.value?.order?.orderNo) return
  // ⚠️ lastOrderSessionId 是 ref，必须取 .value；漏掉会把 Ref 对象当 session_id
  // 发给后端，FastAPI 校验失败返回 422。
  const sid = lastOrderSessionId.value || currentId.value || 'default'
  refundBusy.value = true
  try {
    const r = await api.refundConfirm(refundCard.value.order.orderNo, refundReason.value, sid)
    const p = r && r.data !== undefined && r.code !== undefined ? r.data : r
    const isManual = refundCard.value.plan?.mode === 'manual'
    refundCard.value = null
    if (p?.ok) {
      msgs.value.push({ role: 'ai', text: p.message })
      ElMessage.success('退款已处理')
    } else {
      msgs.value.push({ role: 'ai', text: (p?.message || '退款处理失败') + '\n如果急，也可以点右下角「转人工客服」提交工单。' })
      ElMessage.warning(p?.message || '退款处理失败')
    }
    scroll()
    window.dispatchEvent(new Event('app:refresh-unread'))
  } catch (e) {
    // ⚠️ 422 等 HTTP 层错误时，后端返回的中文在 e.response.data.message，
    //    不能只读 e.message（那只是 axios 的英文 "Request failed with status code 422"）
    const detail = e.response?.data?.message || e.message || '未知错误'
    ElMessage.error('退款失败：' + detail)
    // 校验类错误多半是前端传参问题，把卡片留着让用户能改原因后重试
    if (e.response?.status === 422) {
      console.warn('[refund] 422 参数校验失败', e.response?.data)
    }
  } finally {
    refundBusy.value = false
  }
}

function applyOrderCard(r, sessionId) {
  // ai-service 返回裸 JSON（不走统一 code 包装）
  const payload = r && r.data !== undefined && r.code !== undefined ? r.data : r
  if (!payload || !payload.draft || !Object.keys(payload.draft).length) {
    orderCard.value = null
    return
  }
  const missing = payload.missing || []
  orderCard.value = {
    draft: payload.draft,
    missing,
    missingKeys: missing.map((m) => m.key),
    fee: payload.fee,
    ready: !!payload.ready,
    warning: payload.warning || '',
    sessionId,
  }
  // 预填已有信息，方便用户在输入框里改
  form.receiverName = payload.draft.receiverName || ''
  form.receiverPhone = payload.draft.receiverPhone || ''
  form.receiverAddr = payload.draft.receiverAddr || ''
  form.weight = payload.draft.weight != null ? String(payload.draft.weight) : ''
  scroll()
}

/** 用户在补全框里填完点「补全信息」→ 拼成一句话交给后端重新抽取 */
async function submitSupplement() {
  if (!orderCard.value) return
  const bits = []
  if (form.receiverName.trim()) bits.push('收件人' + form.receiverName.trim())
  if (form.receiverPhone.trim()) bits.push('电话' + form.receiverPhone.trim())
  if (form.receiverAddr.trim()) bits.push('地址' + form.receiverAddr.trim())
  if (form.weight.trim()) bits.push('重量' + form.weight.trim() + '公斤')
  if (!bits.length) { ElMessage.warning('请至少填写一项'); return }
  const sid = orderCard.value.sessionId
  orderBusy.value = true
  try {
    const r = await api.orderParse(bits.join('，'), sid)
    applyOrderCard(r, sid)
  } catch (e) {
    ElMessage.error('提交失败：' + (e.response?.data?.message || e.message))
  } finally {
    orderBusy.value = false
  }
}

/** 确认下单 → 真实创建订单 → 弹支付窗 */
async function confirmOrder() {
  if (!orderCard.value) return
  const sid = orderCard.value.sessionId
  orderBusy.value = true
  try {
    const r = await api.orderConfirm(sid)
    const payload = r && r.data !== undefined && r.code !== undefined ? r.data : r
    if (!payload.ok) {
      ElMessage.error(payload.message || '下单失败')
      return
    }
    createdOrder.value = {
      orderNo: payload.order_no,
      expressNo: payload.express_no,
      fee: payload.fee,
    }
    orderCard.value = null
    msgs.value.push({ role: 'ai', text: '✅ ' + payload.message })
    payOpen.value = true
    scroll()
  } catch (e) {
    ElMessage.error('下单失败：' + (e.response?.data?.message || e.message))
  } finally {
    orderBusy.value = false
  }
}

function closeOrderCard(notify = false) {
  const sid = orderCard.value?.sessionId
  orderCard.value = null
  // 同步清空表单，避免取消后旧信息残留在输入框里
  form.receiverName = ''
  form.receiverPhone = ''
  form.receiverAddr = ''
  form.weight = ''
  if (sid) api.orderReset(sid).catch(() => {})
  // 仅用户主动点击「取消/放弃」时给一条回执，切会话/新建会话保持静默
  if (notify) {
    msgs.value.push({ role: 'ai', text: '✅ 已取消本次寄件下单，草稿已清空。如需重新下单，直接告诉我就行～' })
    scroll()
  }
}

function closeRefundCard(notify = false) {
  refundCard.value = null
  // 同步清空候选列表与退款原因，避免取消后旧 UI/输入残留
  refundCandidates.value = []
  refundReason.value = ''
  // 仅用户主动点击「取消」时给一条回执，退款成功/切会话保持静默
  if (notify) {
    msgs.value.push({ role: 'ai', text: '✅ 已取消本次退款申请。如需重新申请退款，直接告诉我就行～' })
    scroll()
  }
}

/** 支付：预下单 + 发起支付（演示支付方式） */
async function doPay() {
  if (!createdOrder.value) return
  paying.value = true
  try {
    const o = createdOrder.value
    await api.prepay({
      orderNo: o.orderNo,
      expressNo: o.expressNo || '',
      amount: o.fee,
      channel: 'MOCK',
    })
    const r = await api.pay({
      orderNo: o.orderNo,
      expressNo: o.expressNo || '',
      amount: o.fee,
      channel: 'MOCK',
    })
    const info = r.data || null
    payOpen.value = false
    msgs.value.push({
      role: 'ai',
      text: `💰 支付成功！金额 ¥${o.fee}` +
            (info?.tradeNo ? `\n流水号：${info.tradeNo}` : '') +
            '\n快递已进入揽收流程，可在「我的订单」查看实时轨迹。',
    })
    scroll()
    window.dispatchEvent(new Event('app:refresh-unread'))
  } catch (e) {
    ElMessage.error('支付失败：' + (e.response?.data?.message || e.message))
  } finally {
    paying.value = false
  }
}

// ── 转人工：提交工单（userId / username 由网关注入，前端无需传）──
const transferOpen = ref(false)
const tfLoading = ref(false)
const tf = reactive({ type: 'CONSULT', title: '', content: '', orderNo: '' })

function openTransfer() {
  tf.type = 'CONSULT'; tf.title = ''; tf.content = ''; tf.orderNo = ''
  transferOpen.value = true
}
async function submitTransfer() {
  if (!tf.title.trim()) { ElMessage.warning('请填写标题'); return }
  if (!tf.content.trim()) { ElMessage.warning('请填写问题描述'); return }
  tfLoading.value = true
  try {
    const r = await api.createTicket({
      type: tf.type,
      title: tf.title.trim(),
      content: tf.content.trim(),
      orderNo: tf.orderNo.trim() || null
    })
    const id = r.data && r.data.id
    transferOpen.value = false
    msgs.value.push({
      role: 'ai',
      text: (id ? '✅ 已为您创建工单 #' + id + '，' : '✅ 已提交工单，') +
            '客服将尽快为您处理～你也可以继续在这里咨询。'
    })
    scroll()
    // 工单刚建，顶部状态条要立刻出现
    loadTicketBadge()
  } catch (e) {
    ElMessage.error('提交失败：' + (e.response?.data?.message || e.message))
  } finally {
    tfLoading.value = false
  }
}

// ── 新功能 ① 异常件自动诊断 ──
async function loadDiagnose(message, sessionId) {
  try {
    const r = await api.orderDiagnose(message, sessionId)
    if (r && r.ok) {
      diagnoseCard.value = r
    } else {
      diagnoseCard.value = null
    }
    scroll()
  } catch (e) {
    diagnoseCard.value = null
    console.warn('[diagnose] failed', e)
  }
}

// ── 新功能 ② 智能改址改收件人 ──
async function loadUpdatePreview(message, sessionId) {
  try {
    const r = await api.orderUpdatePrepare(message, sessionId)
    if (r && r.ok && r.preview) {
      updateCard.value = r
    } else if (r && r.message) {
      // 需要订单号 / 需要新值：用 AI 文字提示，不弹卡片
      ElMessage.info(r.message)
      updateCard.value = null
    } else {
      updateCard.value = null
    }
    scroll()
  } catch (e) {
    updateCard.value = null
    ElMessage.error('改址预览失败：' + (e.response?.data?.message || e.message))
  }
}

async function confirmUpdate() {
  if (!updateCard.value) return
  const sid = lastOrderSessionId.value || currentId.value || 'default'
  updateBusy.value = true
  try {
    const r = await api.orderUpdateConfirm(sid)
    if (r && r.ok) {
      updateCard.value = null
      msgs.value.push({ role: 'ai', text: '✅ ' + (r.message || '收件信息已更新') })
      ElMessage.success('收件信息已更新')
    } else {
      ElMessage.warning(r?.message || '修改失败')
    }
    scroll()
    window.dispatchEvent(new Event('app:refresh-unread'))
  } catch (e) {
    ElMessage.error('修改失败：' + (e.response?.data?.message || e.message))
  } finally {
    updateBusy.value = false
  }
}

// ── 新功能 ③ 运费/时效预估比价 ──
async function loadQuote(message, sessionId) {
  try {
    const r = await api.orderQuote(message, sessionId)
    if (r && r.ok) quoteCard.value = r
    else quoteCard.value = null
    scroll()
  } catch (e) {
    quoteCard.value = null
    console.warn('[quote] failed', e)
  }
}

// ── 新功能 ④ 超时主动催单提醒 ──
async function loadChase(message, sessionId) {
  try {
    const r = await api.orderChase(message, sessionId)
    if (r && r.ok) chaseCard.value = r
    else chaseCard.value = null
    scroll()
  } catch (e) {
    chaseCard.value = null
    console.warn('[chase] failed', e)
  }
}

// 通知中心点「咨询 AI 支付/退款状态」→ App.vue 切到本页并派发 goto-refund，
// 这里消费预置问题自动发出，AI 会实时去payment-service 查真实流水。
function consumePrefillChat() {
  const q = localStorage.getItem('prefill_chat')
  if (!q) return
  localStorage.removeItem('prefill_chat')
  text.value = q
  nextTick(() => send())
}

onMounted(() => {
  loadSessions()
  window.addEventListener('goto-refund', consumePrefillChat)
  // 若本页是切过来才首次挂载，事件不会触发，这里兜底读一次 localStorage
  nextTick(consumePrefillChat)
  loadTicketBadge()
  // AI 转人工建单后 / 客服回复后，角标要跟着变
  window.addEventListener('app:ticket-changed', loadTicketBadge)
  // 个人中心「我的工单」统计卡 → 切到本页并拉出抽屉
  window.addEventListener('open-tickets', () => openTickets())
})
onBeforeUnmount(() => {
  if (controller) controller.abort()
  window.removeEventListener('goto-refund', consumePrefillChat)
  window.removeEventListener('app:ticket-changed', loadTicketBadge)
})

// ===== 我的工单（抽屉）=====
// 状态条只显示「进行中」工单数量，没工单时完全不占空间，避免常驻一条无用信息。
const ticketDrawer = ref(false)
const ticketFocusId = ref(null)
const ticketDrawerRef = ref(null)
const tkOpenCount = ref(0)
const tkTopTicket = ref('')
const TK_DONE = ['RESOLVED', 'CLOSED']

async function loadTicketBadge() {
  try {
    const r = await api.myTickets()
    const list = (r.data && Array.isArray(r.data)) ? r.data : (Array.isArray(r) ? r : [])
    const open = list.filter(t => !TK_DONE.includes(t.status))
    tkOpenCount.value = open.length
    const top = open[0]
    tkTopTicket.value = top ? `#${top.id} ${top.title || ''}`.trim() : ''
  } catch { /* 角标失败不打扰用户，静默 */ }
}

function openTickets(id = null) {
  ticketFocusId.value = id
  ticketDrawer.value = true
}

/** AI 回复里出现「工单 #16」时把它渲染成可点卡片：点击直达那张工单 */
function onAiTextClick(e) {
  const el = e.target.closest('[data-ticket-id]')
  if (!el) return
  openTickets(Number(el.dataset.ticketId))
}

/**
 * 把 AI 文本按「工单 #数字」切开，普通文本仍是纯文本节点。
 * 不用 v-html —— 避免 XSS；这里只是把匹配到的片段换成带 data 属性的 span。
 */
const TK_LINK_RE = /(工单\s*#\s*\d+)/g
function splitTickets(raw) {
  const t = (raw || '').toString()
  if (!t) return [{ text: '' }]
  const out = []
  let last = 0
  let m
  TK_LINK_RE.lastIndex = 0
  while ((m = TK_LINK_RE.exec(t)) !== null) {
    if (m.index > last) out.push({ text: t.slice(last, m.index) })
    const id = Number((m[1].match(/\d+/) || [])[0])
    out.push({ text: m[1], ticketId: Number.isFinite(id) ? id : null })
    last = m.index + m[0].length
  }
  if (last < t.length) out.push({ text: t.slice(last) })
  return out.length ? out : [{ text: t }]
}
</script>

<style scoped>
.chat {
  position: relative;
  display: flex;
  height: calc(100vh - 112px);
  background: linear-gradient(180deg, rgba(15,23,42,0.55), rgba(8,12,28,0.55));
  border: 1px solid rgba(56,189,248,0.15);
  border-radius: 14px;
  overflow: hidden;
  box-shadow: 0 18px 50px rgba(0,0,0,0.35);
}

/* ── 左侧会话栏 ── */
.side {
  position: relative; z-index: 1;
  width: 248px;
  flex-shrink: 0;
  display: flex; flex-direction: column;
  border-right: 1px solid rgba(56,189,248,0.12);
  background: rgba(8,12,28,0.4);
}
.side-head {
  display: flex; align-items: center; justify-content: space-between;
  padding: 14px 14px 10px;
  border-bottom: 1px solid rgba(56,189,248,0.1);
}
.side-title { color: #fff; font-size: 13px; letter-spacing: 2px; font-weight: 600; }
/* 新会话 / 发送 / 停止按钮：颜色与交互动效统一由 App.vue 全局接管
   （.new-btn / .send-btn 已在全局蓝色主按钮体系内），此处只保留布局尺寸 */
.new-btn {
  padding: 4px 10px !important;
  font-size: 12px !important; letter-spacing: 1px;
}
.sess-list { flex: 1; overflow: auto; padding: 8px; }
.sess {
  display: flex; align-items: center; gap: 8px;
  padding: 10px 10px; margin-bottom: 6px;
  border-radius: 10px; cursor: pointer;
  border: 1px solid transparent;
  transition: background .2s ease, border-color .2s ease;
}
.sess:hover { background: rgba(56,189,248,0.08); }
.sess.active {
  background: linear-gradient(90deg, rgba(56,189,248,0.16), rgba(167,139,250,0.05));
  border-color: rgba(56,189,248,0.3);
}
.sess-main { flex: 1; min-width: 0; }
.sess-title {
  color: #fff; font-size: 13px; font-weight: 500;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.sess-sub {
  color: var(--text-3); font-size: 11px; margin-top: 3px;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.sess-del { color: var(--text-3); cursor: pointer; flex-shrink: 0; opacity: 0; transition: opacity .2s; }
.sess:hover .sess-del { opacity: 1; }
.sess-del:hover { color: var(--danger); }
.tf-side-btn {
  margin: 10px; background: rgba(255,255,255,0.05) !important;
  border: 1px solid rgba(56,189,248,0.2) !important;
  color: var(--text) !important; letter-spacing: 1px;
}

/* ── 右侧对话区 ── */
.main { position: relative; z-index: 1; flex: 1; display: flex; flex-direction: column; min-width: 0; }
.chat-head {
  display: flex; align-items: center; gap: 12px;
  padding: 14px 20px;
  border-bottom: 1px solid rgba(56,189,248,0.15);
  background: linear-gradient(90deg, rgba(56,189,248,0.08), rgba(167,139,250,0.04));
}
.chat-head .dot {
  width: 10px; height: 10px; border-radius: 50%;
  background: #34d399;
  box-shadow: 0 0 0 4px rgba(52,211,153,0.18);
  animation: pulse 2.5s ease-in-out infinite;
}
.chat-head .title { color: #fff; font-weight: 600; letter-spacing: 1px; }
.chat-head .sub { color: var(--text-3); font-size: 12px; margin-top: 2px; }
.head-spacer { flex: 1; }

/* 工单状态条：只在有进行中工单时出现（v-if 控制），不做常驻空占位 */
.tk-bar {
  display: flex; align-items: center; gap: 8px;
  padding: 5px 12px; margin-right: 10px;
  border-radius: 999px; cursor: pointer;
  background: rgba(129, 140, 248, 0.12);
  border: 1px solid rgba(129, 140, 248, 0.32);
  transition: all .18s ease;
}
.tk-bar:hover { background: rgba(129, 140, 248, 0.2); transform: translateY(-1px); }
.tk-bar__ico { font-size: 13px; }
.tk-bar__txt { color: #c7d2fe; font-size: 12.5px; max-width: 260px;
               overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tk-bar__go { color: #a5b4fc; font-size: 12px; flex-shrink: 0; }

/* AI 回复里的「工单 #16」变成可点链接：点开直达那张工单 */
.tk-link {
  color: #7dd3fc; cursor: pointer;
  border-bottom: 1px dashed rgba(125, 211, 252, 0.55);
  transition: color .15s ease;
}
.tk-link:hover { color: #bae6fd; border-bottom-color: #bae6fd; }

.messages { flex: 1; overflow: auto; padding: 18px 22px; }
.msg { display: flex; gap: 10px; margin: 10px 0; align-items: flex-start; }
.msg.user { flex-direction: row-reverse; }
.msg--empty { margin-top: 24px; }

.avatar {
  width: 34px; height: 34px; border-radius: 50%;
  display: grid; place-items: center; font-size: 16px;
  flex-shrink: 0;
  border: 1px solid rgba(56,189,248,0.2);
}
.avatar.ai { background: linear-gradient(135deg, rgba(56,189,248,0.25), rgba(167,139,250,0.25)); }
.avatar.me { background: linear-gradient(135deg, rgba(236,72,153,0.25), rgba(244,114,182,0.25)); }

.bubble {
  max-width: 72%;
  padding: 10px 14px;
  border-radius: 12px;
  white-space: pre-wrap;
  line-height: 1.6;
  font-size: 14px;
}
.msg.user .bubble {
  background: linear-gradient(135deg, #38bdf8, #818cf8);
  color: #fff;
  box-shadow: 0 8px 20px rgba(56,189,248,0.25);
}
.msg.ai .bubble {
  background: rgba(255,255,255,0.06);
  color: #e2e8f0;
  border: 1px solid rgba(255,255,255,0.08);
}

.typing { display: inline-flex; gap: 4px; align-items: center; }
.typing span {
  width: 6px; height: 6px; border-radius: 50%;
  background: var(--accent-1);
  animation: blink 1.2s infinite ease-in-out;
}
.typing span:nth-child(2) { animation-delay: .2s; }
.typing span:nth-child(3) { animation-delay: .4s; }
@keyframes blink { 0%, 80%, 100% { opacity: .3; } 40% { opacity: 1; } }

.input {
  display: flex; gap: 10px;
  padding: 14px 18px;
  border-top: 1px solid rgba(56,189,248,0.15);
  background: rgba(8,12,28,0.55);
  flex-shrink: 0;     /* 关键：不被 .messages(flex:1) 抢高度 */
  min-height: 72px;   /* 兜底：保证输入框永远有可见高度，避免被压成 0 */
}
.chat-input { flex: 1 1 auto; min-width: 0; }  /* el-input 在 flex 容器里必须 flex:1 才不会被压成 0 宽 */
/* 发送按钮：仅保留布局，颜色与动效由 App.vue 全局蓝色主按钮体系接管 */
.send-btn {
  padding: 0 22px !important; letter-spacing: 4px; font-weight: 600;
}
.stop-btn {
  background: linear-gradient(90deg, #f87171, #fb7185) !important;
  border: none !important; color: #fff !important;
  padding: 0 22px !important; letter-spacing: 4px; font-weight: 600;
}

@keyframes pulse {
  0%, 100% { box-shadow: 0 0 0 4px rgba(52,211,153,0.18); }
  50%      { box-shadow: 0 0 0 8px rgba(52,211,153,0.0); }
}
/* ===== AI 代下单：信息确认卡 ===== */
.order-card {
  width: 340px; max-width: 100%;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(180deg, rgba(56,189,248,0.08), rgba(8,12,28,0.5));
  border: 1px solid rgba(56,189,248,0.28);
  box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.oc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.oc-title { color: #fff; font-size: 13.5px; font-weight: 600; letter-spacing: .5px; }
.oc-badge {
  font-size: 11px; padding: 2px 8px; border-radius: 20px;
  color: #fbbf24; background: rgba(251,191,36,0.12);
  border: 1px solid rgba(251,191,36,0.35);
}
.oc-badge.ok { color: #34d399; background: rgba(52,211,153,0.12); border-color: rgba(52,211,153,0.4); }

.oc-rows { display: flex; flex-direction: column; gap: 7px; }
.oc-row { display: flex; align-items: center; gap: 10px; min-height: 28px; }
.oc-k { color: var(--text-3); font-size: 12px; width: 44px; flex-shrink: 0; letter-spacing: 1px; }
.oc-v { color: #e2e8f0; font-size: 13px; word-break: break-all; }
.oc-input { flex: 1; }

.oc-fee {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 11px; padding: 9px 12px; border-radius: 9px;
  background: rgba(52,211,153,0.08); border: 1px solid rgba(52,211,153,0.22);
}
.oc-fee span { color: var(--text-3); font-size: 12px; }
.oc-amount { color: #34d399; font-size: 18px; font-weight: 700; }

.oc-warn {
  margin-top: 8px; padding: 7px 10px; border-radius: 8px;
  font-size: 11.5px; line-height: 1.6; color: #fcd34d;
  background: rgba(251,191,36,0.08); border: 1px solid rgba(251,191,36,0.28);
  white-space: pre-line;
}

/* ===== AI 代退款：退款确认卡 ===== */
.refund-card {
  width: 350px; max-width: 100%;
  padding: 14px 16px; border-radius: 12px;
  background: linear-gradient(180deg, rgba(251,191,36,0.07), rgba(8,12,28,0.5));
  border: 1px solid rgba(251,191,36,0.26);
  box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.refund-card.mode-audit{ border-color: rgba(56,189,248,0.3);
  background: linear-gradient(180deg, rgba(56,189,248,0.08), rgba(8,12,28,0.5)); }
.refund-card.mode-manual{ border-color: rgba(244,114,182,0.3);
  background: linear-gradient(180deg, rgba(244,114,182,0.07), rgba(8,12,28,0.5)); }

.rf-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.rf-title { color: #fff; font-size: 13.5px; font-weight: 600; letter-spacing: .5px; }
.rf-badge {
  font-size: 11px; padding: 2px 8px; border-radius: 20px;
  color: #34d399; background: rgba(52,211,153,0.12); border: 1px solid rgba(52,211,153,0.4);
}
.rf-badge.m-audit { color: #38bdf8; background: rgba(56,189,248,0.12); border-color: rgba(56,189,248,0.4); }
.rf-badge.m-manual { color: #f472b6; background: rgba(244,114,182,0.12); border-color: rgba(244,114,182,0.4); }

.rf-rows { display: flex; flex-direction: column; gap: 7px; }
.rf-row { display: flex; align-items: center; gap: 10px; min-height: 28px; }
.rf-k { color: var(--text-3); font-size: 12px; width: 58px; flex-shrink: 0; letter-spacing: 1px; }
.rf-v { color: #e2e8f0; font-size: 13px; word-break: break-all; }
.rf-amount { color: #fbbf24; font-size: 16px; font-weight: 700; }
.rf-input { flex: 1; }

.rf-hint {
  margin-top: 9px; padding: 7px 10px; border-radius: 8px;
  font-size: 11.5px; line-height: 1.6; color: #94a3b8;
  background: rgba(255,255,255,0.04); border: 1px solid rgba(255,255,255,0.1);
}
.rf-warn {
  margin-top: 8px; padding: 7px 10px; border-radius: 8px;
  font-size: 11.5px; line-height: 1.6; color: #f9a8d4;
  background: rgba(244,114,182,0.08); border: 1px solid rgba(244,114,182,0.28);
}
.rf-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }

/* 可退订单候选列表 */
.rf-cands { display: flex; flex-direction: column; gap: 6px; }
.rf-cand {
  display: flex; align-items: center; justify-content: space-between;
  padding: 8px 11px; border-radius: 9px; cursor: pointer;
  font-size: 12px; color: #cbd5e1;
  background: rgba(15,23,42,0.5); border: 1px solid rgba(56,189,248,0.18);
  transition: border-color .18s, background .18s, transform .12s;
}
.rf-cand:hover { border-color: rgba(56,189,248,0.5); background: rgba(56,189,248,0.1); transform: translateY(-1px); }
.rf-cand-amount { color: #fbbf24; font-weight: 700; }
.rf-cand-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.rf-cand-exp { font-size: 11px; color: var(--text-3); }

.oc-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }

/* 支付弹窗 */
.pay-box { display: flex; flex-direction: column; gap: 10px; }
.ps-row { display: flex; align-items: center; justify-content: space-between; font-size: 13px; color: var(--text-3); }
.ps-row b { color: #e2e8f0; }
.pay-amount { color: #34d399; font-size: 19px; font-weight: 700; }

/* ── 支付弹窗：融入深色天空蓝主题 ── */
/* 单号做成主题描边胶囊，和 AI 消息里的 mono 单号视觉呼应 */
.ps-no {
  font-family: "Cascadia Code", "JetBrains Mono", Consolas, monospace;
  font-size: 12px;
  color: var(--accent-1) !important;
  background: rgba(56, 189, 248, 0.10);
  border: 1px solid rgba(56, 189, 248, 0.28);
  border-radius: 6px;
  padding: 3px 9px;
  letter-spacing: .3px;
}
/* 应付金额单独提为一张主题卡片，视觉重心落在付款金额上 */
.ps-amount-card {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-top: 4px;
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(135deg, rgba(56, 189, 248, 0.14), rgba(167, 139, 250, 0.12));
  border: 1px solid rgba(56, 189, 248, 0.32);
}
.ps-amount-card .lbl {
  font-size: 13px;
  color: var(--text-2);
}
/* 金额渐变文字，与登录页极光风格一致 */
.ps-amount-card .pay-amount {
  font-size: 26px;
  background: linear-gradient(90deg, #7dd3fc, #a78bfa);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
  text-shadow: none;
}
.mono { font-family: "Cascadia Code", "JetBrains Mono", "Menlo", monospace; font-size: 12.5px; }

/* ===== ① 异常件诊断卡 ===== */
.diag-card {
  width: 360px; max-width: 100%; padding: 14px 16px; border-radius: 12px;
  background: linear-gradient(180deg, rgba(52,211,153,0.07), rgba(8,12,28,0.5));
  border: 1px solid rgba(52,211,153,0.26); box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.diag-card.exc {
  background: linear-gradient(180deg, rgba(244,63,94,0.09), rgba(8,12,28,0.5));
  border-color: rgba(244,63,94,0.34);
}
.dg-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.dg-title { color: #fff; font-size: 13.5px; font-weight: 600; }
.dg-badge { font-size: 11px; padding: 2px 8px; border-radius: 20px; color: #f43f5e;
  background: rgba(244,63,94,0.12); border: 1px solid rgba(244,63,94,0.4); }
.dg-badge.ok { color: #34d399; background: rgba(52,211,153,0.12); border-color: rgba(52,211,153,0.4); }
.dg-body { display: flex; flex-direction: column; gap: 7px; }
.dg-row { display: flex; gap: 10px; font-size: 13px; }
.dg-k { color: var(--text-3); font-size: 12px; width: 52px; flex-shrink: 0; letter-spacing: 1px; }
.dg-v { color: #e2e8f0; word-break: break-all; }
.dg-advice { margin-top: 6px; padding: 9px 11px; border-radius: 9px; background: rgba(255,255,255,0.04);
  border: 1px solid rgba(255,255,255,0.1); }
.dg-advice-h { color: #fbbf24; font-size: 12px; margin-bottom: 4px; font-weight: 600; }
.dg-advice-b { color: #cbd5e1; font-size: 12.5px; line-height: 1.7; white-space: pre-line; }
.dg-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }

/* ===== ② 改址改收件人卡 ===== */
.upd-card {
  width: 380px; max-width: 100%; padding: 14px 16px; border-radius: 12px;
  background: linear-gradient(180deg, rgba(167,139,250,0.08), rgba(8,12,28,0.5));
  border: 1px solid rgba(167,139,250,0.3); box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.up-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.up-title { color: #fff; font-size: 13.5px; font-weight: 600; }
.up-badge { font-size: 11px; color: #a78bfa; background: rgba(167,139,250,0.12);
  border: 1px solid rgba(167,139,250,0.4); padding: 2px 8px; border-radius: 20px; }
.up-rows { display: flex; flex-direction: column; gap: 8px; }
.up-row { display: flex; align-items: center; gap: 8px; font-size: 12.5px; }
.up-k { color: var(--text-3); width: 44px; flex-shrink: 0; letter-spacing: 1px; }
.up-cur { color: #94a3b8; text-decoration: line-through; }
.up-arrow { color: #a78bfa; }
.up-next { color: #e2e8f0; font-weight: 600; }
.up-next.chg { color: #a78bfa; }
.up-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }

/* ===== ③ 运费/时效比价卡 ===== */
.quote-card {
  width: 360px; max-width: 100%; padding: 14px 16px; border-radius: 12px;
  background: linear-gradient(180deg, rgba(56,189,248,0.08), rgba(8,12,28,0.5));
  border: 1px solid rgba(56,189,248,0.28); box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.qc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.qc-title { color: #fff; font-size: 13.5px; font-weight: 600; }
.qc-weight { color: var(--text-3); font-size: 12px; }
.qc-tiers { display: flex; gap: 10px; }
.qc-tier { flex: 1; padding: 10px; border-radius: 10px; text-align: center;
  background: rgba(15,23,42,0.5); border: 1px solid rgba(255,255,255,0.08); position: relative; }
.qc-tier.urgent { border-color: rgba(244,114,182,0.3); }
.qc-tier.rec { border-color: rgba(52,211,153,0.6); box-shadow: 0 0 0 2px rgba(52,211,153,0.18); }
.qc-tier-h { color: var(--text-3); font-size: 12px; }
.qc-fee { color: #38bdf8; font-size: 18px; font-weight: 700; margin: 4px 0; }
.qc-tier.urgent .qc-fee { color: #f472b6; }
.qc-eta { color: #cbd5e1; font-size: 11px; line-height: 1.5; }
.qc-rec-tag { position: absolute; top: -8px; right: 8px; font-size: 10px; padding: 1px 7px;
  border-radius: 20px; background: #34d399; color: #04210f; font-weight: 700; }
.qc-actions { display: flex; justify-content: flex-end; margin-top: 12px; }

/* ===== ④ 超时催单卡 ===== */
.chase-card {
  width: 380px; max-width: 100%; padding: 14px 16px; border-radius: 12px;
  background: linear-gradient(180deg, rgba(251,191,36,0.07), rgba(8,12,28,0.5));
  border: 1px solid rgba(251,191,36,0.28); box-shadow: 0 10px 30px rgba(0,0,0,0.28);
}
.ch-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.ch-title { color: #fff; font-size: 13.5px; font-weight: 600; }
.ch-badge { font-size: 11px; padding: 2px 8px; border-radius: 20px; color: #fbbf24;
  background: rgba(251,191,36,0.14); border: 1px solid rgba(251,191,36,0.45); }
.ch-rows { display: flex; flex-direction: column; gap: 7px; }
.ch-row { display: flex; align-items: center; justify-content: space-between; gap: 8px;
  padding: 8px 10px; border-radius: 9px; background: rgba(15,23,42,0.5);
  border: 1px solid rgba(255,255,255,0.08); }
.ch-row.od { border-color: rgba(244,63,94,0.4); background: rgba(244,63,94,0.06); }
.ch-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.ch-exp { font-size: 11px; color: var(--text-3); }
.ch-rec { font-size: 12px; color: #cbd5e1; }
.ch-meta { flex-shrink: 0; }
.ch-tag { font-size: 11px; padding: 2px 8px; border-radius: 20px; color: #34d399;
  background: rgba(52,211,153,0.12); border: 1px solid rgba(52,211,153,0.4); }
.ch-tag.od { color: #f43f5e; background: rgba(244,63,94,0.14); border-color: rgba(244,63,94,0.45); }
.ch-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }
</style>
