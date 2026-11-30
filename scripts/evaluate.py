"""Evaluate the running retrieval and answer APIs using a disposable knowledge base."""
import argparse
import json
import math
import re
import statistics
import time
from datetime import datetime, timezone
from pathlib import Path

from bench_api import Client

ROOT = Path(__file__).resolve().parents[1]


def percentile(values, q):
    return sorted(values)[max(0, math.ceil(len(values) * q) - 1)] if values else None


def relevance(hits, expected):
    found = set()
    ranks = []
    scores = {}
    for rank in range(1, 6):
        if rank <= len(hits):
            doc = hits[rank - 1]["documentId"]
            if doc in expected and doc not in found:
                found.add(doc)
                ranks.append(rank)
        if rank in (1, 3, 5):
            scores[f"recallAt{rank}"] = len(found) / len(expected)
    scores["precisionAt5"] = len(found) / 5
    scores["mrr"] = 1 / ranks[0] if ranks else 0
    return scores


def check_answer(reply, expected, evidence):
    numbers = [int(n) for n in re.findall(r"\[(\d+)\]", reply["answer"])]
    sources = reply["sources"]
    valid = bool(numbers) and all(1 <= n <= len(sources) for n in numbers)
    evidence_match = valid and any(
        sources[n - 1]["documentId"] in expected and evidence.casefold() in sources[n - 1]["content"].casefold()
        for n in numbers)
    return {"citationValid": valid, "citedExpectedEvidence": evidence_match, "answer": reply["answer"],
            "citedDocuments": [s["documentId"] for s in sources]}


def measure(client, kb, label, ids, strategy, args):
    expected = {ids[name] for name in label["relevantDocuments"]}
    request = {"question": label["question"], "strategy": strategy, "topK": 5}
    retrieved = client.request("/search", "POST", dict(request, knowledgeBaseId=kb))
    hits = retrieved["sources"]
    result = {"question": label["question"], "strategy": strategy, "expectedDocumentIds": sorted(expected),
              "receivedChunkIds": [s["chunkId"] for s in hits], **relevance(hits, expected),
              "retrievalMs": retrieved["retrievalTimeMs"], "vectorMs": retrieved.get("vectorTimeMs")}
    if args.answers:
        session = client.request("/chat/sessions", "POST", {"knowledgeBaseId": kb, "title": "Evaluation"})
        started = time.perf_counter()
        reply = client.request(f"/chat/sessions/{session['id']}/messages", "POST", request)
        result["answerMs"] = (time.perf_counter() - started) * 1000
        result.update(check_answer(reply, expected, label["evidence"]))
    return result


def summary(rows, strategy):
    result = {"strategy": strategy}
    for key in ("recallAt1", "recallAt3", "recallAt5", "precisionAt5", "mrr"):
        result[key] = statistics.mean(r[key] for r in rows)
    times = [r["retrievalMs"] for r in rows]
    answers = [r for r in rows if "answerMs" in r]
    result.update(retrievalP50Ms=percentile(times, .5), retrievalP95Ms=percentile(times, .95),
                  answerP95Ms=percentile([r["answerMs"] for r in answers], .95),
                  citationValidity=statistics.mean(int(r["citationValid"]) for r in answers) if answers else None)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--output", type=Path, default=ROOT / "benchmarks/results/fieldguide.json")
    parser.add_argument("--answers", action="store_true")
    parser.add_argument("--keep", action="store_true", help="Retain the evaluation knowledge base.")
    parser.add_argument("--timeout", type=int, default=900, help="Indexing timeout per document, seconds.")
    args = parser.parse_args()
    dataset = json.loads((ROOT / "benchmarks/fieldguide.json").read_text(encoding="utf-8"))
    client = Client(args.base)
    kb = client.request("/knowledge-bases", "POST", {"name": dataset["knowledgeBase"], "description": "Retrieval evaluation"})["id"]
    rows = []
    summaries = []
    try:
        ids = {}
        for file in sorted((ROOT / "examples/fieldguide").glob("*.md")):
            row = client.upload(kb, file.name, file.read_bytes())
            ids[file.name] = row["id"]
        for doc_id in ids.values():
            client.wait(doc_id, args.timeout)
        for strategy in dataset["strategies"]:
            measured = []
            for position, label in enumerate(dataset["cases"], start=1):
                measured.append(measure(client, kb, label, ids, strategy, args))
                print(f"{strategy}: completed case {position} of {len(dataset['cases'])}", flush=True)
            rows.extend(measured)
            summaries.append(summary(measured, strategy))
        submission = {"caseCount": len(dataset["cases"]), "strategies": summaries}
        run = {"knowledgeBaseId": kb, "measuredAt": datetime.now(timezone.utc).isoformat(), "cases": rows, **submission}
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(run, indent=2), encoding="utf-8")
        client.request("/evaluation/results", "POST", submission)
        print(json.dumps(summaries, indent=2))
    finally:
        if not args.keep:
            client.request(f"/knowledge-bases/{kb}", "DELETE")


if __name__ == "__main__":
    main()
