"""Generate and query an isolated synthetic collection through the real ingestion API."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from io import BytesIO
from pathlib import Path
import random
import time

from bench_api import Client
from evaluate import percentile


def section(number, rng):
    partitions = rng.sample(range(1, 8000), 36)
    return (f"# Shard {number}\n\nSegment {number} validates its cursor against revision {number * 19}. "
            "Its supported partition offsets are " + ", ".join(map(str, partitions)) + ".\n\n")


def short_pages(start, count, rng):
    from reportlab.pdfgen.canvas import Canvas
    output = BytesIO()
    pdf = Canvas(output, pagesize=(480, 180), invariant=True, pageCompression=1)
    for number in range(start, start + count):
        pdf.drawString(24, 144, f"Shard {number} validates cursor revision {number * 19}.")
        pdf.drawString(24, 120, f"The partition offset is {rng.randrange(8000)}.")
        pdf.showPage()
    pdf.save()
    return output.getvalue()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--base", default="http://localhost:8080")
    p.add_argument("--chunks", type=int, default=10000)
    p.add_argument("--requests", type=int, default=100)
    p.add_argument("--concurrency", type=int, choices=range(1, 17), default=1)
    p.add_argument("--timeout", type=int, default=3600)
    p.add_argument("--seed", type=int, default=14)
    p.add_argument("--short-pages", action="store_true", help="Use one short PDF page per chunk. Requires ReportLab.")
    p.add_argument("--keep", action="store_true")
    p.add_argument("--output", type=Path, default=Path("benchmarks/results/load.json"))
    args = p.parse_args()
    if min(args.chunks, args.requests, args.timeout) <= 0:
        p.error("Chunks, requests and timeout must be positive.")
    client = Client(args.base)
    kb = client.request("/knowledge-bases", "POST", {"name": "Retrieval load trial", "description": "Generated shard notes"})["id"]
    rng = random.Random(args.seed)
    count = 0
    number = 0
    try:
        while count < args.chunks:
            start = number
            if args.short_pages:
                number += min(500, args.chunks - count)
                content = short_pages(start, number - start, rng)
                doc = client.upload(kb, f"shards-{start}.pdf", content)
            else:
                number += min(512, max(8, (args.chunks - count) * 3))
                content = "".join(section(i, rng) for i in range(start, number)).encode()
                doc = client.upload(kb, f"shards-{start}.md", content)
            complete = client.wait(doc["id"], args.timeout)
            if complete["chunkCount"] < 1:
                raise RuntimeError("Ingestion yielded an empty document.")
            count += complete["chunkCount"]
            print(f"{count} chunks indexed", flush=True)

        def search(i):
            started = time.perf_counter()
            row = client.request("/search", "POST", {"knowledgeBaseId": kb, "topK": 5, "strategy": "VECTOR",
                "question": f"What cursor revision does shard {(i * 37) % number} validate for trial {i}?"})
            return {"wallMs": (time.perf_counter() - started) * 1000, "retrievalMs": row["retrievalTimeMs"],
                    "vectorMs": row.get("vectorTimeMs"), "hitCount": len(row["sources"])}

        with ThreadPoolExecutor(args.concurrency) as pool:
            rows = list(pool.map(search, range(args.requests)))
        vector_times = [r["vectorMs"] for r in rows if r["vectorMs"] is not None]
        output = {"knowledgeBaseId": kb, "seed": args.seed, "corpus": "short PDF pages" if args.short_pages else "Markdown notes",
                  "indexedChunks": count, "concurrency": args.concurrency,
                  "requests": rows, "vectorP95Ms": percentile(vector_times, .95),
                  "retrievalP95Ms": percentile([r["retrievalMs"] for r in rows], .95)}
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(output, indent=2), encoding="utf-8")
        print(f"Saved {args.output}")
    finally:
        if not args.keep:
            client.request(f"/knowledge-bases/{kb}", "DELETE")


if __name__ == "__main__":
    main()
