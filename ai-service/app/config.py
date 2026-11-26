from pydantic_settings import BaseSettings, SettingsConfigDict

# 把 .env 里的变量同时注入 os.environ：
# pydantic 的 env_file 只喂给 Settings 实例，memory.py 等用 os.environ.get
# 直接读的模块读不到；load_dotenv() 让两套读取方式都能看到 .env。
try:
    from dotenv import load_dotenv
    load_dotenv()
except Exception:
    pass  # 没装 python-dotenv 也不影响 Settings 自身工作


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env", extra="ignore", env_file_encoding="utf-8"
    )

    # ===== LLM（OpenAI 兼容对话接口）=====
    # 注意：用户提供的 http://114.132.164.19 实际是「AI 图像生成」服务，不是对话 LLM。
    # 请在这里换成真正的对话 LLM 地址（DeepSeek / 通义 / OpenAI / Ollama 等）。
    llm_base_url: str = "https://api.deepseek.com/v1"
    llm_api_key: str = ""
    llm_model: str = "deepseek-chat"
    llm_mock: bool = True  # True=内置模板应答，无需外部 LLM 即可演示

    # ===== 物流微服务（Java logistics-service，Nacos 已注册）=====
    # 真实运单在 logistics-service（8084）的 /waybills/{expressNo}。
    # 历史遗留的 express-service（8081 + MongoDB）已退役，禁调。
    # 可走 Nacos 网关（http://127.0.0.1:8080/api/logistics/waybills/{no}），
    # 也可直连同机 Java 进程（http://127.0.0.1:8084/waybills/{no}）。默认直连，更轻。
    logistics_service_url: str = "http://127.0.0.1:8084"

    # 内部调用令牌：logistics-service 的运单读接口（/waybills/{no}）已加归属校验，
    # 普通用户只能查自己的运单。ai-service 直连 8084 时不代表某个用户身份，
    # 故带此内部令牌放行（与 Java 侧 common/InternalApi.TOKEN 同一个值）。
    # 网关会剥离外网伪造的该头，公网用户无法伪造。
    internal_api_token: str = "CHANGE_ME_INTERNAL_TOKEN"  # 部署时从 .env 注入真实值，禁止明文

    # ===== 下单 / 支付微服务（AI 代下单用）=====
    # ⚠️ 直连会绕过 Gateway，ai-service 必须自己带 X-User-Id 头（order_tools._headers）。
    # ⚠️ 写死 127.0.0.1：Java 服务由 svc.sh 以独立进程运行，不是 Docker 网络，
    #    不能用 http://order-service 这种服务名。
    order_service_url: str = "http://127.0.0.1:8083"
    payment_service_url: str = "http://127.0.0.1:8086"
    # 转人工退款时建工单用
    ticket_service_url: str = "http://127.0.0.1:8088"

    # ===== AI 图像生成（用户提供的写真 key，可选工具）=====
    img_base_url: str = "http://114.132.164.19"
    img_api_key: str = ""  # 从 .env 读取，不要硬编码到源码

    # ===== 会话记忆存储后端 =====
    # file（默认）：仅 JSON 文件，重启不丢，零依赖。
    # hybrid：file 为真相之源（先写）+ Redis 为共享缓存副本（后写），
    #         缓存 miss/被 LRU 淘汰时从文件回填；Redis 故障自动降级 file。
    #         memory.py 用 os.environ 直接读（MEMORY_BACKEND/REDIS_*），此处仅作文档与默认值。
    memory_backend: str = "file"
    redis_host: str = "127.0.0.1"
    redis_port: int = 6379
    redis_db: int = 0
    redis_password: str = ""

    # ===== 服务本体 =====
    host: str = "0.0.0.0"
    port: int = 8000


settings = Settings()
