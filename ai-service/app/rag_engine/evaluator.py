"""RAGAS 离线评测（可选依赖，仅评测时加载，不进主链路）。

评测集格式（JSON 数组，放在 ai-service/data/rag_eval/dataset.json）：
    [
      {"question": "跨省快递一般几天到？", "reference": "一般 2-4 天..."},
      {"question": "可以寄易碎品吗？", "reference": "可以，需保价..."}
    ]

指标：faithfulness（忠实度）、answer_relevancy（答案相关性）、context_recall（上下文召回）。
依赖 ragas 未安装时返回 quick 近似指标并明确标注「非 RAGAS」，绝不冒充。

用法：
    from app.rag_engine.evaluator import evaluate_dataset
    report = evaluate_dataset("data/rag_eval/dataset.json", output="data/rag_eval/report.json")
"""
import json
import logging
import os
from pathlib import Path

logger = logging.getLogger(__name__)


def load_dataset(path):
    """读取评测集，兼容 list / {"samples": [...]} / {"dataset": [...]} 三种格式。"""
    raw = Path(path).read_text(encoding="utf-8")
    data = json.loads(raw)
    if isinstance(data, dict):
        items = data.get("samples") or data.get("dataset") or []
    else:
        items = data
    samples = []
    for item in items:
        if not isinstance(item, dict):
            continue
        question = item.get("question") or item.get("query")
        if not question:
            continue
        reference = item.get("reference") or item.get("answer") or item.get("ground_truth") or ""
        samples.append({"question": str(question), "reference": str(reference)})
    return samples


def _bigrams(text):
    text = "".join(str(text or "").split())
    return {text[i:i + 2] for i in range(len(text) - 1)}


def quick_eval(rows):
    """纯字符串近似指标：依赖缺失时给出可对比的数字，但不是 RAGAS 分数。"""
    if not rows:
        return {"samples": 0, "context_recall_proxy": 0.0, "groundedness_proxy": 0.0}
    recalls, grounded = [], []
    for row in rows:
        ctx = "".join(row.get("retrieved_contexts") or [])
        ref = _bigrams(row.get("reference", ""))
        ans = _bigrams(row.get("response", ""))
        ctx_set = _bigrams(ctx)
        recalls.append(len(ref & ctx_set) / len(ref) if ref else 0.0)
        grounded.append(len(ans & ctx_set) / len(ans) if ans else 0.0)
    return {
        "samples": len(rows),
        "context_recall_proxy": round(sum(recalls) / len(recalls), 4),
        "groundedness_proxy": round(sum(grounded) / len(grounded), 4),
        "note": "字符串 bigram 近似指标，仅供冒烟对比，不是 RAGAS 分数",
    }


def _ragas_stack():
    """构造 ragas 所需的 LLM / Embeddings；任何版本差异都返回错误说明。"""
    try:
        from app.config import settings  # 延迟导入
        from ragas import evaluate
        from ragas.embeddings import LangchainEmbeddingsWrapper
        from ragas.llms import LangchainLLMWrapper
        from ragas.metrics import answer_relevancy, context_recall, faithfulness
        from langchain_core.embeddings import Embeddings
        from langchain_openai import ChatOpenAI

        from app.rag import DashScopeEmbeddings

        class _Emb(Embeddings):
            def __init__(self, inner):
                self._inner = inner

            def embed_documents(self, texts):
                return self._inner.embed_documents(texts)

            def embed_query(self, text):
                return self._inner.embed_query(text)

        chat = ChatOpenAI(
            model=os.getenv("RAGAS_LLM_MODEL") or settings.llm_model,
            base_url=os.getenv("RAGAS_LLM_BASE_URL") or settings.llm_base_url,
            api_key=os.getenv("RAGAS_LLM_API_KEY") or settings.llm_api_key,
            temperature=0,
            max_tokens=512,
        )
        emb = _Emb(DashScopeEmbeddings(api_key=settings.llm_api_key))
        return {
            "evaluate": evaluate,
            "metrics": [faithfulness, answer_relevancy, context_recall],
            "llm": LangchainLLMWrapper(chat),
            "embeddings": LangchainEmbeddingsWrapper(emb),
        }
    except Exception as exc:
        return {"error": str(exc)}


def evaluate_dataset(dataset_path, rag_store=None, output=None):
    """跑评测集并返回报告字典；不抛异常给调用方。"""
    try:
        samples = load_dataset(dataset_path)
    except Exception as exc:
        return {"error": "评测集读取失败: {0}".format(exc)}

    if not samples:
        return {"error": "评测集为空或格式不符"}

    if rag_store is None:
        from app.rag import rag as rag_store

    rows = []
    for sample in samples:
        try:
            result = rag_store.answer(sample["question"])
            from app.rag_engine.citation import strip_numbers

            rows.append({
                "user_input": sample["question"],
                "response": result.get("answer", ""),
                "retrieved_contexts": strip_numbers(result.get("context", [])),
                "reference": sample["reference"],
            })
        except Exception as exc:
            logger.warning("评测样本跳过: %s", exc)

    report = {"samples": len(rows), "quick": quick_eval(rows)}

    stack = _ragas_stack()
    if "error" in stack:
        report["error"] = "RAGAS 不可用: {0}".format(stack["error"])
        report["ragas"] = None
    else:
        try:
            from datasets import Dataset

            ds = Dataset.from_list(rows)
            result = stack["evaluate"](
                ds,
                metrics=stack["metrics"],
                llm=stack["llm"],
                embeddings=stack["embeddings"],
            )
            report["ragas"] = {
                key: float(value)
                for key, value in result.items()
                if isinstance(value, (int, float))
            }
        except Exception as exc:
            report["error"] = "RAGAS 评测失败: {0}".format(exc)
            report["ragas"] = None

    if output:
        try:
            path = Path(output)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(
                json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
            )
            report["report_path"] = str(path)
        except Exception as exc:
            logger.warning("评测报告写入失败: %s", exc)

    return report
