"""Small HTTP client shared by the reproducible evaluation commands."""
import json
import time
import uuid
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen


class Client:
    def __init__(self, base):
        url = urlsplit(base)
        if url.scheme not in ("http", "https") or not url.hostname:
            raise ValueError("Supply an HTTP API base URL.")
        self.base = base.rstrip("/")

    def request(self, path, method="GET", data=None, content_type="application/json"):
        if data is not None and not isinstance(data, bytes):
            data = json.dumps(data).encode("utf-8")
        req = Request(self.base + "/api" + path, method=method, data=data,
                      headers={"Content-Type": content_type, "Accept": "application/json"})
        try:
            with urlopen(req, timeout=300) as response:
                payload = response.read()
        except HTTPError as err:
            raise RuntimeError(f"{method} {path} returned HTTP {err.code}") from err
        return json.loads(payload) if payload else None

    def upload(self, kb, filename, data):
        boundary = uuid.uuid4().hex
        mime = "application/pdf" if filename.endswith(".pdf") else "text/plain"
        header = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
                  f'Content-Type: {mime}\r\n\r\n').encode("ascii")
        body = header + data + f"\r\n--{boundary}--\r\n".encode()
        return self.request(f"/knowledge-bases/{kb}/documents", "POST", body, f"multipart/form-data; boundary={boundary}")

    def wait(self, doc_id, timeout):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            doc = self.request(f"/documents/{doc_id}")
            if doc["status"] == "INDEXED":
                return doc
            if doc["status"] == "FAILED":
                raise RuntimeError(f"Document {doc_id} failed indexing: {doc.get('errorMessage')}")
            time.sleep(1)
        raise TimeoutError(f"Document {doc_id} did not finish indexing within {timeout} seconds.")
