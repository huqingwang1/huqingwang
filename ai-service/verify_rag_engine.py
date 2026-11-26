"""rag_engine 自测：不依赖 rank_bm25 / jieba / httpx / ragas 也能运行。

运行：python verify_rag_engine.py
覆盖：分词降级、RRF 公式、混合检索两路、rerank 解析与降级、查询改写降级、
      引用编号、评测集读取、rag.retrieve 新旧两条路径、提示词兼容性。
"""
import json
import os
import sys
import tempfile
import types
from pathlib import Path
from types import SimpleNamespace

AI_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(AI_DIR))

# 本地没有第三方依赖：用轻量 stub 替代配置与 openai，只测本模块自身逻辑
cfg = types.ModuleType("app.config")


class _Settings:
    llm_api_key = ""
    llm_mock = True
    llm_base_url = "https://example.invalid/v1"
    llm_model = "test-model"


cfg.settings = _Settings()
sys.modules["app.config"] = cfg
oa = types.ModuleType("openai")
oa.OpenAI = lambda *a, **k: None
sys.modules["openai"] = oa

PASS = []
FAIL = []


def check(name, fn):
    try:
        fn()
        PASS.append(name)
        print("  PASS  " + name)
    except Exception as exc:
        FAIL.append((name, exc))
        print("  FAIL  " + name + " -> " + repr(exc))


def test_tokenize():
    from app.rag_engine.hybrid_retriever import tokenize

    words = tokenize("跨省快递一般几天到")
    assert words and all(w.strip() for w in words), words


def test_rrf_formula():
    from app.rag_engine.hybrid_retriever import HybridRetriever

    fused = HybridRetriever.rrf([["A", "B", "C"], ["B", "C", "A"]], k=60)
    scores = dict(fused)
    assert abs(scores["A"] - (1 / 61 + 1 / 63)) < 1e-9, scores
    # B 在两路分别排第 2、第 1，RRF 分数应高于 A（第 1、第 3）
    assert scores["B"] > scores["A"] > scores["C"], scores
    single = dict(HybridRetriever.rrf([["X", "Y"]], k=60))
    assert abs(single["X"] - 1 / 61) < 1e-9, single


class _FakeStore:
    def __init__(self, chunks=None, vs=None):
        self.chunks = chunks or []
        self._vs = vs
        self._hybrid = None

    def answer(self, query):
        return {"answer": "测试答案 [1]", "context": ["[1] " + self.chunks[0]]}


class _FakeVS:
    def __init__(self, texts):
        self.texts = texts

    def similarity_search(self, query, k):
        return [SimpleNamespace(page_content=t) for t in self.texts[:k]]


def test_hybrid_no_deps():
    from app.rag_engine.hybrid_retriever import HybridRetriever

    store = _FakeStore(chunks=["跨省快递一般 2 到 4 天"])
    assert HybridRetriever(store).retrieve("跨省快递", 3) == []


def test_hybrid_vector_path():
    from app.rag_engine.hybrid_retriever import HybridRetriever

    texts = ["跨省快递一般 2 到 4 天", "易碎品需要保价", "支持货到付款"]
    store = _FakeStore(chunks=texts, vs=_FakeVS(texts))
    out = HybridRetriever(store).retrieve("跨省快递", 2)
    assert len(out) == 2 and out[0] == texts[0], out


def test_rerank_disabled_and_no_config():
    from app.rag_engine.reranker import rerank

    docs = ["a", "b", "c"]
    assert rerank("q", docs, 2) == ["a", "b"]
    os.environ["RERANK_ENABLED"] = "true"
    try:
        assert rerank("q", docs, 2) == ["a", "b"]
    finally:
        os.environ.pop("RERANK_ENABLED", None)


def test_rerank_parse():
    from app.rag_engine.reranker import _parse

    docs = ["A", "B", "C"]
    dashscope = {"output": {"results": [
        {"index": 1, "relevance_score": 0.9},
        {"index": 0, "relevance_score": 0.2},
    ]}}
    assert _parse(dashscope, docs) == ["B", "A"]
    compatible = {"results": [
        {"index": 2, "relevance_score": 0.8},
        {"index": 0, "relevance_score": 0.5},
    ]}
    assert _parse(compatible, docs) == ["C", "A"]


def test_rewrite_default_and_mock():
    from app.rag_engine.query_rewriter import rewrite_query

    assert rewrite_query("跨省快递几天") == "跨省快递几天"
    os.environ["RAG_QUERY_REWRITE_ENABLED"] = "true"
    try:
        assert rewrite_query("跨省快递几天") == "跨省快递几天"
    finally:
        os.environ.pop("RAG_QUERY_REWRITE_ENABLED", None)


def test_citation():
    from app.rag_engine.citation import (
        extract_citations, number_context, strip_numbers, validate_citations,
    )

    assert number_context(["a", "b"]) == ["[1] a", "[2] b"]
    assert strip_numbers(["[1] a", "[2] b"]) == ["a", "b"]
    assert extract_citations("见 [1] 和 [12]") == [1, 12]
    assert validate_citations("见 [1] 和 [2]", 2)
    assert not validate_citations("见 [3]", 2)
    assert not validate_citations("见 [0]", 2)


def test_rag_retrieve_engine_path():
    from app import rag as rag_module

    texts = ["跨省快递一般 2 到 4 天", "易碎品需要保价", "支持货到付款"]
    store = rag_module.rag
    old = (store._vs, store.chunks, store.embeddings, store._ready, store._hybrid)
    try:
        store._vs = _FakeVS(texts)
        store.chunks = texts
        store.embeddings = []
        store._ready = True
        store._hybrid = None
        out = store.retrieve("跨省快递", 2)
        assert len(out) == 2 and out[0].startswith("[1] "), out
    finally:
        store._vs, store.chunks, store.embeddings, store._ready, store._hybrid = old


def test_rag_retrieve_legacy_fallback():
    from app import rag as rag_module

    store = rag_module.rag
    old = (store._vs, store.chunks, store.embeddings, store._ready, store._hybrid)
    try:
        store._vs = None
        store.chunks = ["跨省快递一般 2 到 4 天", "易碎品需要保价"]
        store.embeddings = []
        store._ready = True
        store._hybrid = None
        out = store.retrieve("跨省快递", 3)
        assert out == ["跨省快递一般 2 到 4 天"], out
    finally:
        store._vs, store.chunks, store.embeddings, store._ready, store._hybrid = old


def test_rag_engine_kill_switch():
    from app import rag as rag_module

    texts = ["跨省快递一般 2 到 4 天"]
    store = rag_module.rag
    old = (store._vs, store.chunks, store.embeddings, store._ready, store._hybrid)
    try:
        store._vs = _FakeVS(texts)
        store.chunks = texts
        store.embeddings = []
        store._ready = True
        store._hybrid = None
        os.environ["RAG_ENGINE_ENABLED"] = "false"
        try:
            out = store.retrieve("跨省快递", 2)
            assert out == texts and not out[0].startswith("[1]"), out
        finally:
            os.environ.pop("RAG_ENGINE_ENABLED", None)
    finally:
        store._vs, store.chunks, store.embeddings, store._ready, store._hybrid = old


def test_evaluator_dataset_and_report():
    from app.rag_engine.evaluator import evaluate_dataset, load_dataset

    with tempfile.TemporaryDirectory() as tmp:
        ds = Path(tmp) / "dataset.json"
        ds.write_text(json.dumps([
            {"question": "跨省几天", "reference": "跨省快递一般 2 到 4 天"},
            {"question": "能否保价", "reference": "易碎品需要保价"},
        ], ensure_ascii=False), encoding="utf-8")
        samples = load_dataset(str(ds))
        assert len(samples) == 2 and samples[0]["question"] == "跨省几天"

        report = evaluate_dataset(str(ds), rag_store=_FakeStore(["跨省一般 2 天"]),
                                  output=str(Path(tmp) / "report.json"))
        assert report["samples"] == 2, report
        assert report["quick"]["samples"] == 2, report
        assert "RAGAS" in str(report.get("error", "")), report
        assert Path(report["report_path"]).is_file(), report


def test_prompts_compatible():
    from app.prompts import QA_USER_TEMPLATE

    rendered = QA_USER_TEMPLATE.format(ctx_text="[1] 跨省 2 天", message="几天到")
    assert "[1]" in rendered and "来源：物流帮助中心" in rendered, rendered


if __name__ == "__main__":
    print("=== rag_engine 自测（无第三方依赖）===")
    for name, fn in [
        ("分词降级", test_tokenize),
        ("RRF 融合公式", test_rrf_formula),
        ("混合检索：无依赖回退", test_hybrid_no_deps),
        ("混合检索：向量路", test_hybrid_vector_path),
        ("重排：默认关闭与配置缺失", test_rerank_disabled_and_no_config),
        ("重排：两种响应解析", test_rerank_parse),
        ("查询改写：默认关闭与 mock", test_rewrite_default_and_mock),
        ("引用编号与校验", test_citation),
        ("rag.retrieve 新引擎路径", test_rag_retrieve_engine_path),
        ("rag.retrieve 原逻辑降级", test_rag_retrieve_legacy_fallback),
        ("总开关关闭", test_rag_engine_kill_switch),
        ("评测集读取与报告", test_evaluator_dataset_and_report),
        ("提示词兼容性", test_prompts_compatible),
    ]:
        check(name, fn)
    print("\n结果: PASS {0} / FAIL {1}".format(len(PASS), len(FAIL)))
    sys.exit(1 if FAIL else 0)
