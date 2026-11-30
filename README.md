# DevMind

Your technical knowledge, powered by AI.

DevMind gives developers a local workspace for asking questions about their own documentation and source code. Import a reference, wait for indexing, then open a chat or compare search results. Expand a citation to inspect the passage that reached the model. Ollama runs both models on your hardware.

![A local Qwen answer with its numbered citation and the expanded source passage](docs/screenshots/cited-answer.png)

## Run locally

Install Docker with Compose 2.24 or newer. On Windows use Docker Desktop with Linux containers. Allow space for container images, both model downloads (about 3.2 GB combined), and your indexes. Start with 16 GB of system RAM. A GPU can reduce generation latency.

```sh
docker compose up --build -d
docker compose exec ollama ollama pull qwen3:4b
docker compose exec ollama ollama pull qwen3-embedding:0.6b
```

Open [the workspace](http://localhost:3000), [API health](http://localhost:8080/actuator/health), or [Swagger UI](http://localhost:8080/swagger-ui/index.html). Health checks report model availability. Create a knowledge base and upload `examples/fieldguide/lease-renewal.md`. Once its status reads **INDEXED**, ask “When does the coordinator release a runner’s partition?” and expand the citation to check the answer.

To use a host installation, run both `ollama pull` commands on the host. Set `OLLAMA_BASE_URL=http://host.docker.internal:11434` in a local `.env`. Ensure that Ollama accepts connections from the Docker bridge, then run `docker compose up --build -d postgres qdrant redis backend frontend`. Keep model access restricted to your machine and its Docker network.

## Workspace

[View the workspace screenshot](docs/screenshots/workspace.png).

- Create and edit knowledge bases, manage documents, retry failed ingestion, and inspect chunk text with page or line metadata.
- Import an authorized public GitHub repository at a branch. A sync resolves an immutable commit and updates changed files.
- Switch among cosine vector retrieval, BM25 keyword search, and hybrid retrieval with reciprocal rank fusion. Use the search playground to inspect candidates independently of generation.
- Stream answers, stop generation, revisit conversations and open source excerpts. Historical citations retain the evidence used at answer time.
- Run the labeled evaluation and inspect strategy summaries in the workspace.

## Architecture

```mermaid
flowchart LR
    UI[React workspace] --> API[Spring Boot modular monolith]
    API --> PG[(PostgreSQL metadata and lexical index)]
    API --> Q[(Qdrant HNSW)]
    API --> R[(Redis candidate cache)]
    API --> O[Ollama models]
    API --> G[GitHub API]
```

### Document ingestion

```mermaid
flowchart LR
    Upload --> Validate --> Checksum --> Transaction[Save metadata, payload and job]
    Transaction --> Extract --> Chunk --> Embed --> Upsert[Upsert vectors]
    Upsert --> Publish[Publish chunks and revision in PostgreSQL]
```

### Answer generation

```mermaid
flowchart LR
    Question --> Retrieve[Retrieve within selected knowledge base]
    Retrieve --> Rank[Rank and bound evidence]
    Rank --> Prompt[Number excerpts and include bounded history]
    Prompt --> Generate[Ollama generation]
    Generate --> Validate[Validate citation numbers]
    Validate --> Persist[Save completed turn and source snapshots]
```

PostgreSQL owns document visibility, jobs, source material, and chat history. A generated text-search vector on each chunk supplies lexical term positions. Qdrant stores dense vectors with knowledge base and document filters. Redis stores expiring candidate IDs and scores.

## Stack and layout

Java 21, Maven, Spring Boot 3.5.8, Spring AI 1.1.0, Spring Data JPA, JDBC, Flyway, Tika, PDFBox, Actuator, Micrometer and springdoc run the backend. React 18, TypeScript, Vite, Tailwind, TanStack Query and React Router power the workspace. Compose pins PostgreSQL 16, Qdrant, Redis and Ollama images.

| Directory | Contents |
| --- | --- |
| backend/ | Feature packages, prompts and schema migrations |
| frontend/ | Workspace, unit tests and nginx reverse proxy |
| examples/ | Optional original technical notes |
| benchmarks/ | Labeled questions and optional local evaluation outputs |
| scripts/ | Evaluation, scale generation and live smoke check |
| .github/workflows/ | Build and image checks |

## Configuration

Copy `.env.example` to `.env` to override Compose defaults (`Copy-Item .env.example .env` in PowerShell). Use a local database password before initializing the PostgreSQL volume. Changing that variable later does not rotate an existing database password.

| Variable | Default | Purpose |
| --- | --- | --- |
| WEB_PORT / API_PORT | 3000 / 8080 | Loopback ports. Compose configures browser origins from these values. |
| OLLAMA_BASE_URL | http://ollama:11434 in Compose | Model server |
| CHAT_MODEL / EMBEDDING_MODEL | qwen3:4b / qwen3-embedding:0.6b | Local model tags |
| TEMPERATURE / MAX_GENERATED_TOKENS | 0.1 / 1024 | Generation controls |
| CONTEXT_WINDOW / CONTEXT_CHAR_LIMIT | 8192 / 6000 | Model tokens / source text characters |
| REQUEST_TIMEOUT / MODEL_TIMEOUT_SECONDS | 120s / 120 | HTTP timeout / generation deadline |
| CHUNK_SIZE / CHUNK_OVERLAP | 500 / 100 | Approximate subword units |
| CACHE_ENABLED / CACHE_TTL_SECONDS | true / 300 | Retrieval cache |
| RETRIEVAL_TOP_K / SIMILARITY_THRESHOLD | 5 / 0.28 | Candidate selection |
| RETRIEVAL_STRATEGY / RERANK_ENABLED | HYBRID / true | Default search configuration |
| REQUESTS_PER_MINUTE | 600 | Shared local API request budget |

For native backend development, set `JAVA_HOME` to JDK 21 and start the three data services with Compose. Set `DATABASE_URL=jdbc:postgresql://localhost:55432/devmind`, `QDRANT_URL=http://localhost:16333`, and `SPRING_DATA_REDIS_PORT=16379` in the backend process environment. Run `./mvnw spring-boot:run` in `backend/` (`.\mvnw.cmd spring-boot:run` on Windows). In `frontend/`, use Node.js 22.18+, `npm ci` and `npm run dev`.

## HTTP examples

```sh
curl -X POST http://localhost:8080/api/knowledge-bases -H 'Content-Type: application/json' -d '{"name":"Runbooks","description":"Operations notes"}'
curl -F 'file=@examples/fieldguide/lease-renewal.md' http://localhost:8080/api/knowledge-bases/KB_UUID/documents
curl -X POST http://localhost:8080/api/search -H 'Content-Type: application/json' -d '{"knowledgeBaseId":"KB_UUID","question":"How do leases expire?","strategy":"HYBRID","topK":5}'
```

Replace KB_UUID with the returned UUID and choose an existing document path.

## Verification and evaluation

Run `./mvnw package` in `backend/` with Java 21. In `frontend/` run `npm ci`, `npm run lint`, `npm run typecheck`, `npm test` and `npm run build`.

With both real models installed, run `python scripts/smoke.py` from the repository root. The check creates its own base, indexes a note, searches, verifies the answer and citation, checks saved history, deletes the document and tests all three search strategies again. Use `python scripts/evaluate.py --answers --output benchmarks/results/fieldguide.json` for labeled evaluation and `python scripts/load.py --help` for collection-scale measurements.

The evaluation compares VECTOR, KEYWORD and HYBRID retrieval on eight original labeled questions. Recall@K measures relevant documents retrieved among the first K chunks. Precision@5 divides relevant results by five. MRR is the reciprocal rank of the first relevant result. Latency uses nearest-rank percentiles. Citation validity checks that bracketed source numbers resolve to returned sources. It does not judge whether every answer claim is supported.

Recorded results on the sample set were Recall@1, @3 and @5 of 1.00 for all three strategies. Precision@5 was 0.20 and MRR was 1.00. Retrieval p50/p95 in milliseconds was VECTOR 295/655, KEYWORD 18/552 and HYBRID 265/413. The sample has only eight questions, so these measurements do not predict broader accuracy.

A separate synthetic load run indexed 10,000 short PDF page chunks. At concurrency one, the 100 vector queries measured p95 Qdrant latency of 119 ms. The target below 100 ms was not met in that run. The fixture uses short pages and measures collection scale, not typical 500-token text chunks.

To reproduce the 10,000 chunk fixture, install ReportLab with `python -m pip install reportlab==4.4.4`, then run `python scripts/load.py --short-pages --chunks 10000 --requests 100 --concurrency 1`. Outputs are saved under `benchmarks/results/` and ignored by Git. Use `python scripts/reconcile.py` to compare indexed chunk IDs with Qdrant and `--repair` to schedule reindexing for mismatches.

## Operating limits

DevMind is a single-user, single-backend application intended for a trusted local machine. Its API has no user authentication, so do not expose it to untrusted networks. PDF extraction requires a text layer. Token counts are approximate. Citation validation confirms source identifiers but does not prove that every claim follows from the cited text. GitHub secret filtering is heuristic. Query-time BM25 corpus statistics favor simplicity on personal collections. Future improvements include OCR and model-specific tokenization.

Original project code is available under the [MIT License](LICENSE).
