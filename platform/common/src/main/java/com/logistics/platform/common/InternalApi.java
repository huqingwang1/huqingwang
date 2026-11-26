package com.logistics.platform.common;

/**
 * 内部服务间调用专用令牌。
 *
 * <p>问题背景（P0-2 运单接口越权）：
 * logistics-service 的建单 / 取消 / 改标签 三个写接口，原本同时暴露在公网网关
 * {@code /api/logistics/**} 下，任何登录用户甚至匿名（直连内网端口）都能伪造运单状态。
 * 但这些接口只有 order-service / payment-service 等内部服务会调用，从不接受外部请求。</p>
 *
 * <p>修复模型（与 AuthzAspect 同源思路）：
 * <ul>
 *   <li>内部服务调用 logistics 时，在请求头带上 {@link #TOKEN}（网关白名单之外的内网约定）；</li>
 *   <li>网关对 logistics 路由加 {@code RemoveRequestHeader=X-Internal-Token}，把外网传入的同名头剥离，
 *       攻击者即便知道令牌值，也无法经网关把它送到下游；</li>
 *   <li>logistics 在三个写接口上校验该头，缺失或不匹配一律 403。</li>
 * </ul>
 * 这样外部请求（无论普通用户还是伪造头）都被拦在网关之外，而内部直连 127.0.0.1 的调用不受影响。</p>
 */
public final class InternalApi {

    private InternalApi() {}

    /** 内部服务间调用令牌。仅内部服务与 logistics 共享，网关会剥离外网传入的同名头。 */
    public static final String TOKEN = "CHANGE_ME_INTERNAL_TOKEN"; // 部署时通过配置注入，禁止明文

    /** 内部服务间调用使用的请求头名（与网关 RemoveRequestHeader 对应）。 */
    public static final String HEADER = "X-Internal-Token";
}
