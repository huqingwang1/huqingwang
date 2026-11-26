# 灰度发布与线上稳定性（对应方案 A 流程设计第 16 节）

灰度发布配合**后期服务器部署（K8s / 网关 / Nacos）**落地，本目录提供配置与说明。

## 一、金丝雀发布流程

1. 新版本实例打标 `version=canary` 部署，仅占少量副本（如 1/20）。
2. Gateway 根据用户命中（userId % 100 < `gray.release-ratio`）在请求头打 `x-canary: true`
   （见 `gateway/.../AuthGlobalFilter.java`）。
3. 结合自定义 `ReactiveLoadBalancer`：带 `x-canary` 头路由到 canary 实例，否则走 stable。
4. 监控达标（错误率/时延）→ 逐步调大 `gray.release-ratio` 直至 100% → 下线旧版本。
5. 异常自动回滚：Sentinel 熔断 + 告警触发回滚脚本。

> 注：当前 `AuthGlobalFilter` 已具备「命中灰度比例打 x-canary 头」能力；生产环境需再配合
> 自定义负载均衡器消费该头完成真实路由分流。

## 二、Nacos 配置热更新（免重启）

`gateway` 的 `gray.release-ratio` 已用 `@RefreshScope` 读取，在 Nacos 控制台
`配置管理 → 配置列表 → Data ID=gateway.yaml, Group=LOGISTICS` 修改后即时生效。

示例见同目录 `gateway-gray.yaml`。

## 三、Sentinel 限流 / 熔断

各微服务引入 `spring-cloud-alibaba-sentinel`，在 Nacos 下发流控规则（见 `sentinel-rules.json`）。
Gateway 侧亦可用 Sentinel 网关流控实现接口级限流。

## 四、配置清单

| 文件 | 作用 |
|------|------|
| `gateway-gray.yaml` | Nacos 灰度比例配置示例 |
| `sentinel-rules.json` | Sentinel 流控/降级规则示例 |
| `canary-deploy.yaml` | K8s 金丝雀部署（示例片段） |
