"""Run a full local-model smoke check against the live HTTP API."""
import argparse
import uuid
from bench_api import Client
from evaluate import check_answer


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--base", default="http://localhost:8080")
    p.add_argument("--timeout", type=int, default=900)
    args = p.parse_args()
    client = Client(args.base)
    kb = client.request("/knowledge-bases", "POST", {"name": "Smoke " + uuid.uuid4().hex[:8], "description": "Live verification"})["id"]
    question = {"question": "How often must a runner renew an amber lease?", "strategy": "HYBRID", "topK": 5}
    try:
        doc = client.upload(kb, "amber-leases.md", b"# Amber leases\n\nA runner must renew an amber lease every nineteen seconds.")
        client.wait(doc["id"], args.timeout)
        result = client.request("/search", "POST", dict(question, knowledgeBaseId=kb))
        if not result["sources"] or result["sources"][0]["documentId"] != doc["id"]:
            raise RuntimeError("Uploaded document was missing from retrieval.")
        session = client.request("/chat/sessions", "POST", {"knowledgeBaseId": kb, "title": "Smoke"})
        path = f"/chat/sessions/{session['id']}/messages"
        reply = client.request(path, "POST", question)
        judged = check_answer(reply, {doc["id"]}, "nineteen seconds")
        if not judged["citedExpectedEvidence"] or not any(word in reply["answer"].lower() for word in ("nineteen","19")):
            raise RuntimeError("The answer was missing the expected fact or its citation.")
        if not any(m["content"] == reply["answer"] for m in client.request(path)):
            raise RuntimeError("The completed answer was missing from chat history.")
        client.request(f"/documents/{doc['id']}", "DELETE")
        for strategy in ("VECTOR", "KEYWORD", "HYBRID"):
            after = client.request("/search", "POST", dict(question, knowledgeBaseId=kb, strategy=strategy))
            if after["sources"]:
                raise RuntimeError(f"{strategy} returned a deleted document.")
        print("Live ingestion, retrieval, grounded answer, history, and deletion checks passed.")
    finally:
        client.request(f"/knowledge-bases/{kb}", "DELETE")


if __name__ == "__main__":
    main()
