#!/bin/bash
# 端到端链路验证（在服务器本机执行）
# 覆盖：账号规范校验 → 注册登录 → Gateway 鉴权 → 下单 → 运单 → MQ 通知
#       → AI 文案 → 查件缓存 → 看板 → 支付失败回滚一致性
GW=http://127.0.0.1:8080
pass=0; fail=0
ck() { # ck <名称> <期望子串> <实际>
  if echo "$3" | grep -q "$2"; then echo "  ✅ $1"; pass=$((pass+1));
  else echo "  ❌ $1"; echo "     got: $(echo "$3" | head -c 300)"; fail=$((fail+1)); fi
}
# 仅字母随机串（符合“用户名/密码只能英文”的规范）
randletters() { cat /dev/urandom | tr -dc 'a-zA-Z' | head -c "$1"; }

echo "=========== 0) 账号规范校验（服务端） ==========="
NV=$(curl -s -m 15 -X POST "$GW/api/auth/register" -H "Content-Type: application/json" \
     -d '{"username":"tom123","password":"abc","phone":"13900000001"}')
ck "用户名含数字被拒(提示仅英文)" '英文字母' "$NV"

NV2=$(curl -s -m 15 -X POST "$GW/api/auth/register" -H "Content-Type: application/json" \
      -d '{"username":"tom","password":"abc123","phone":"13900000001"}')
ck "密码含数字被拒(提示仅英文)" '英文字母' "$NV2"

NV3=$(curl -s -m 15 -X POST "$GW/api/auth/register" -H "Content-Type: application/json" \
      -d '{"username":"tom","password":"abc","phone":"2390000000"}')
ck "手机号非1开头/非11位被拒" '11 位' "$NV3"

echo "=========== 1) 用户注册 / 登录（经 Gateway 白名单） ==========="
U="user$(randletters 6)"
P="pass$(randletters 4)"
echo "  测试账号: $U / $P / 13900000001"
R=$(curl -s -m 15 -X POST "$GW/api/auth/register" -H "Content-Type: application/json" \
     -d "{\"username\":\"$U\",\"password\":\"$P\",\"phone\":\"13900000001\"}")
ck "注册(合规账号)" '"code":200' "$R"

L=$(curl -s -m 15 -X POST "$GW/api/auth/login" -H "Content-Type: application/json" \
     -d "{\"username\":\"$U\",\"password\":\"$P\"}")
ck "登录" '"code":200' "$L"
TOKEN=$(echo "$L" | sed -n 's/.*"data":"\([^"]*\)".*/\1/p')
echo "  token len=${#TOKEN}"
AUTH="Authorization: Bearer $TOKEN"

LN=$(curl -s -m 15 -X POST "$GW/api/auth/login" -H "Content-Type: application/json" \
     -d '{"username":"nobodyxyz","password":"abc"}')
ck "登录不存在用户提示去注册" '用户不存在' "$LN"

echo "=========== 2) Gateway 鉴权拦截（无 token 应被拒） ==========="
NA=$(curl -s -m 15 -o /dev/null -w "%{http_code}" "$GW/api/user/me")
ck "无 token 被拦截(401)" "401" "$NA"
ME=$(curl -s -m 15 "$GW/api/user/me" -H "$AUTH")
ck "带 token 取用户信息" '"username"' "$ME"

echo "=========== 3) 快递查询（Redis 两级缓存） ==========="
T1=$(curl -s -m 15 "$GW/api/express/track?no=SF1234567890" -H "$AUTH")
ck "首次查件(回源+写缓存)" "顺丰" "$T1"
T2=$(curl -s -m 15 "$GW/api/express/track?no=SF1234567890" -H "$AUTH")
ck "二次查件(缓存命中)" "顺丰" "$T2"
echo "  redis keys: $(docker exec redis redis-cli keys 'track:*' 2>/dev/null | tr '\n' ' ')"

echo "=========== 4) 运费估算 + 下单 ==========="
FEE=$(curl -s -m 15 "$GW/api/orders/estimate?weight=3" -H "$AUTH")
ck "运费估算" '"code":200' "$FEE"
ORD=$(curl -s -m 20 -X POST "$GW/api/orders" -H "$AUTH" -H "Content-Type: application/json" \
      -d '{"senderName":"李四","senderPhone":"13700000001","senderAddr":"上海市浦东新区世纪大道 1 号","receiverName":"张三","receiverPhone":"13700000002","receiverAddr":"杭州市西湖区文三路 100 号","goodsDesc":"数码配件","weight":3}')
ck "创建订单(联动生成运单)" '"code":200' "$ORD"
EXPNO=$(echo "$ORD" | sed -n 's/.*"expressNo":"\([^"]*\)".*/\1/p')
echo "  expressNo=$EXPNO"

echo "=========== 5) 运单状态变更 → RocketMQ → 通知 + 报表 ==========="
if [ -n "$EXPNO" ]; then
  ST=$(curl -s -m 20 -X POST -G "$GW/api/logistics/waybills/$EXPNO/status" -H "$AUTH" \
       --data-urlencode "status=EXCEPTION" \
       --data-urlencode "exceptionType=DAMAGED" \
       --data-urlencode "detail=运输途中外包装破损")
  ck "上报异常状态(发 MQ)" '"code":200' "$ST"
  echo "  等待 MQ 消费 + AI 文案生成 (12s)..."; sleep 12
  NO=$(curl -s -m 15 "$GW/api/notifications/$EXPNO" -H "$AUTH")
  ck "通知已落库(AI 文案)" '"code":200' "$NO"
  echo "  notification: $(echo "$NO" | head -c 400)"
else
  echo "  ⚠️ 跳过：未取到 expressNo"; fail=$((fail+1))
fi

echo "=========== 6) AI 智能客服（通义千问） ==========="
AI=$(curl -s -m 40 -X POST "$GW/api/ai/chat" -H "$AUTH" -H "Content-Type: application/json" \
     -d '{"session_id":"e2e-1","message":"帮我查一下 SF1234567890 到哪了"}')
ck "AI 查件意图" '"reply"' "$AI"
echo "  reply: $(echo "$AI" | head -c 400)"
AI2=$(curl -s -m 40 -X POST "$GW/api/ai/chat" -H "$AUTH" -H "Content-Type: application/json" \
      -d '{"session_id":"e2e-1","message":"你们发货后多久能到？超时了怎么赔付？"}')
ck "AI RAG 知识库问答" '"reply"' "$AI2"
echo "  reply: $(echo "$AI2" | head -c 400)"

echo "=========== 7) 支付 + 失败回滚一致性 ==========="
PAY=$(curl -s -m 15 -X POST "$GW/api/pay/prepay" -H "$AUTH" -H "Content-Type: application/json" \
      -d "{\"orderNo\":\"$EXPNO\",\"amount\":23.00}")
ck "支付预下单" '"code":200' "$PAY"

ONO="RB$(randletters 8)"
# 失败分支：channel=FAIL 应抛异常并整体回滚（不残留 PENDING）
RB1=$(curl -s -m 15 -X POST "$GW/api/pay/pay" -H "$AUTH" -H "Content-Type: application/json" \
      -d "{\"orderNo\":\"$ONO\",\"amount\":10.00,\"channel\":\"FAIL\"}")
ck "支付失败返回错误" '"code":500' "$RB1"
# 重试同单号应成功：证明上一步的 PENDING 已回滚，否则会报“已发起支付”
RB2=$(curl -s -m 15 -X POST "$GW/api/pay/pay" -H "$AUTH" -H "Content-Type: application/json" \
      -d "{\"orderNo\":\"$ONO\",\"amount\":10.00,\"channel\":\"MOCK\"}")
ck "回滚后同单号可再次支付(一致性)" '"code":200' "$RB2"

echo "=========== 8) 数据看板（MQ 聚合） ==========="
DB=$(curl -s -m 15 "$GW/api/report/dashboard" -H "$AUTH")
ck "看板统计" '"code":200' "$DB"
echo "  dashboard: $(echo "$DB" | head -c 400)"

echo
echo "==================== 结果 ===================="
echo "  通过 $pass 项，失败 $fail 项"
[ $fail -eq 0 ] && echo "  🎉 全链路跑通" || echo "  ⚠️ 有失败项，见上方 got 内容"
