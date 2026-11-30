"""Audit indexed documents against Qdrant and optionally enqueue their reindexing."""
import argparse
import hashlib
import json
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from bench_api import Client


def expected_ids(document_id, count):
    # Match Java UUID.nameUUIDFromBytes, which hashes the raw UTF-8 name.
    return {
        str(uuid.UUID(bytes=hashlib.md5(f"{document_id}/{i}".encode(), usedforsecurity=False).digest(), version=3))
        for i in range(count)
    }


def stored_ids(endpoint, base_id, document_id):
    query = {
        "filter": {"must": [
            {"key": "knowledge_base_id", "match": {"value": base_id}},
            {"key": "document_id", "match": {"value": document_id}},
        ]},
        "limit": 256, "with_payload": False, "with_vector": False,
    }
    ids = set()
    while True:
        req = Request(endpoint.rstrip("/") + "/collections/devmind_chunks/points/scroll",
                      data=json.dumps(query).encode(), headers={"Content-Type": "application/json"})
        try:
            with urlopen(req, timeout=30) as response:
                result = json.load(response)["result"]
        except HTTPError as error:
            if error.code == 404:
                return set()
            raise
        ids.update(str(point["id"]) for point in result["points"])
        offset = result.get("next_page_offset")
        if offset is None:
            return ids
        query["offset"] = offset


def pages(client, path):
    page = 0
    while True:
        items = client.request(f"{path}?page={page}&size=100")
        yield from items
        if len(items) < 100:
            return
        page += 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--qdrant", default="http://localhost:16333")
    parser.add_argument("--knowledge-base", type=uuid.UUID)
    parser.add_argument("--repair", action="store_true", help="Queue reindexing for mismatches")
    args = parser.parse_args()
    client = Client(args.base)
    bases = ([client.request(f"/knowledge-bases/{args.knowledge_base}")] if args.knowledge_base
             else pages(client, "/knowledge-bases"))
    audited = mismatches = queued = 0
    for base in bases:
        for doc in pages(client, f"/knowledge-bases/{base['id']}/documents"):
            if doc["status"] != "INDEXED":
                continue
            wanted = expected_ids(doc["id"], doc["chunkCount"])
            found = stored_ids(args.qdrant, base["id"], doc["id"])
            audited += 1
            if wanted == found:
                continue
            latest = client.request(f"/documents/{doc['id']}")
            if latest["updatedAt"] != doc["updatedAt"] or latest["status"] != "INDEXED":
                continue
            mismatches += 1
            print(f"{doc['id']}: missing={len(wanted-found)} unexpected={len(found-wanted)}")
            if args.repair:
                client.request(f"/documents/{doc['id']}/reindex", "POST")
                queued += 1
    print(f"Checked {audited} indexed documents; {mismatches} mismatches; {queued} reindex jobs queued.")
    return int(mismatches > 0)


if __name__ == "__main__":
    raise SystemExit(main())
