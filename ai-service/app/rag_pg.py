"""
RAG 持久化版（pgvector）——生产化替代内存版 rag.py。

依赖（生产环境按需安装，沙箱未安装、不自动运行）：
    pip install psycopg2-binary pgvector openai

使用：
    在 .env 中设置 RAG_BACKEND=pg 与 RAG_PG_DSN=postgresql://user:pass@host:5432/db
    rag.py 会自动切换本模块（失败则回退内存版）。

表结构（首次 build 自动创建）：
    CREATE TABLE knowledge_chunks (
        id      serial primary key,
        text    text,
        embedding vector(1536)      -- 与通义千问 text-embedding-v2 维度一致
    );
"""
import os
import psycopg2
from pgvector.psycopg2 import register_vector
from openai import OpenAI

from app.config import settings
from app import rag as mem_rag  # 复用知识库内容与 embedding 调用

EMBED_DIM = 1536
EMBED_MODEL = "text-embedding-v2"


def _dsn() -> str:
    return os.getenv("RAG_PG_DSN", "")


def _client() -> OpenAI:
    return OpenAI(base_url=settings.llm_base_url, api_key=settings.llm_api_key)


def _embed(texts):
    return _client().embeddings.create(model=EMBED_MODEL, input=texts).data


def build():
    """建表 + 写入知识库向量。"""
    dsn = _dsn()
    if not dsn:
        raise RuntimeError("RAG_PG_DSN 未配置")
    conn = psycopg2.connect(dsn)
    register_vector(conn)
    cur = conn.cursor()
    cur.execute("""
        CREATE TABLE IF NOT EXISTS knowledge_chunks (
            id serial primary key,
            text text,
            embedding vector(%s)
        );
    """, (EMBED_DIM,))
    conn.commit()

    texts = [c["text"] for c in mem_rag.KNOWLEDGE]
    # 分批避免超长
    batch = 32
    for i in range(0, len(texts), batch):
        chunk = texts[i:i + batch]
        emb = _embed(chunk)
        for t, e in zip(chunk, emb):
            cur.execute(
                "INSERT INTO knowledge_chunks (text, embedding) VALUES (%s, %s)",
                (t, e.embedding),
            )
    conn.commit()
    cur.close()
    conn.close()


def retrieve(query: str, top_k: int = 3):
    """向量相似度检索（余弦距离）。"""
    dsn = _dsn()
    if not dsn:
        raise RuntimeError("RAG_PG_DSN 未配置")
    conn = psycopg2.connect(dsn)
    register_vector(conn)
    cur = conn.cursor()
    q_emb = _embed([query])[0].embedding
    cur.execute(
        """
        SELECT text, 1 - (embedding <=> %s::vector) AS score
        FROM knowledge_chunks
        ORDER BY embedding <=> %s::vector
        LIMIT %s
        """,
        (q_emb, q_emb, top_k),
    )
    rows = cur.fetchall()
    cur.close()
    conn.close()
    return [r[0] for r in rows]
