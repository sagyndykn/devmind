import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  BookOpen,
  FileText,
  Folder,
  GitBranch,
  Github,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
  Upload,
} from "lucide-react";
import { api, json, type Base, type Doc, type Repo } from "./api";
import { Dialog, Notice, useAction } from "./ui";

export function BaseForm({
  base,
  close,
  onSave,
}: {
  base?: Base;
  close: () => void;
  onSave: (id: string) => void;
}) {
  const [name, setName] = useState(base?.name ?? ""),
    [description, setDescription] = useState(base?.description ?? "");
  const action = useAction();
  return (
    <Dialog
      title={base ? "Edit knowledge base" : "Create knowledge base"}
      close={close}
    >
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void action.run(async () => {
            const row = await api<Base>(
              "/api/knowledge-bases" + (base ? "/" + base.id : ""),
              json(base ? "PATCH" : "POST", {
                name: name.trim(),
                description: description.trim(),
              }),
            );
            onSave(row?.id ?? base!.id);
            close();
          });
        }}
      >
        <label>
          Name
          <input
            autoFocus
            required
            maxLength={120}
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Engineering handbook"
          />
        </label>
        <label>
          Description <small>Optional</small>
          <textarea
            value={description}
            maxLength={1000}
            onChange={(e) => setDescription(e.target.value)}
            placeholder="What belongs in this collection?"
          />
        </label>
        <Notice error={action.error} />
        <footer>
          <button type="button" onClick={close}>
            Cancel
          </button>
          <button className="primary" disabled={action.busy || !name.trim()}>
            {base ? "Save changes" : "Create base"}
          </button>
        </footer>
      </form>
    </Dialog>
  );
}
export function UploadDialog({
  kb,
  close,
  onSave,
}: {
  kb: string;
  close: () => void;
  onSave: () => void;
}) {
  const [file, setFile] = useState<File>(),
    [drag, setDrag] = useState(false);
  const action = useAction(() => {
    onSave();
    close();
  });
  return (
    <Dialog title="Upload document" close={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (file)
            void action.run(async () => {
              if (file.size > 20 * 1024 * 1024)
                throw new Error("Choose a file smaller than 20 MB.");
              const data = new FormData();
              data.append("file", file);
              await api("/api/knowledge-bases/" + kb + "/documents", {
                method: "POST",
                body: data,
              });
            });
        }}
      >
        <label
          className={"drop " + (drag ? "drag" : "")}
          onDragOver={(e) => {
            e.preventDefault();
            setDrag(true);
          }}
          onDragLeave={() => setDrag(false)}
          onDrop={(e) => {
            e.preventDefault();
            setDrag(false);
            setFile(e.dataTransfer.files[0]);
          }}
        >
          <Upload />
          <strong>{file?.name || "Drop a file or browse"}</strong>
          <span>PDF, Markdown or plain text · Up to 20 MB</span>
          <input
            type="file"
            aria-label="Choose document"
            accept=".pdf,.txt,.md,.markdown"
            onChange={(e) => setFile(e.target.files?.[0])}
          />
        </label>
        <Notice error={action.error} />
        <footer>
          <button type="button" onClick={close}>
            Cancel
          </button>
          <button className="primary" disabled={!file || action.busy}>
            {action.busy ? "Uploading…" : "Upload"}
          </button>
        </footer>
      </form>
    </Dialog>
  );
}
export function ImportDialog({
  kb,
  close,
  onSave,
}: {
  kb: string;
  close: () => void;
  onSave: () => void;
}) {
  const [url, setUrl] = useState(""),
    [branch, setBranch] = useState("main"),
    [authorized, allow] = useState(false);
  const action = useAction(() => {
    onSave();
    close();
  });
  return (
    <Dialog title="Import repository" close={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void action.run(() =>
            api(
              "/api/knowledge-bases/" + kb + "/repositories",
              json("POST", { url, branch, authorized }),
            ),
          );
        }}
      >
        <label>
          Public GitHub repository
          <input
            type="url"
            required
            autoFocus
            placeholder="https://github.com/owner/project"
            value={url}
            onChange={(e) => setUrl(e.target.value)}
          />
        </label>
        <label>
          Branch
          <input
            required
            value={branch}
            onChange={(e) => setBranch(e.target.value)}
          />
        </label>
        <label className="check">
          <input
            type="checkbox"
            required
            checked={authorized}
            onChange={(e) => allow(e.target.checked)}
          />
          I own this repository or have permission to index it.
        </label>
        <Notice error={action.error} />
        <footer>
          <button type="button" onClick={close}>
            Cancel
          </button>
          <button className="primary" disabled={!authorized || action.busy}>
            Import
          </button>
        </footer>
      </form>
    </Dialog>
  );
}
export function Bases({
  bases,
  select,
  create,
  edit,
}: {
  bases: Base[];
  select: (id: string) => void;
  create: () => void;
  edit: (b: Base) => void;
}) {
  const client = useQueryClient(),
    action = useAction(() => void client.invalidateQueries());
  return (
    <section className="page">
      <div className="heading">
        <div>
          <h1>Knowledge bases</h1>
          <p>Your collections of indexed technical knowledge.</p>
        </div>
        <button className="primary" onClick={create}>
          <Plus />
          Create base
        </button>
      </div>
      <Notice error={action.error} />
      <div className="base-grid">
        {bases.map((b) => (
          <article className="card" key={b.id}>
            <Folder className="accent" />
            <h2>{b.name}</h2>
            <p>{b.description}</p>
            <small>
              {b.documentCount} documents · {b.chunkCount} chunks
            </small>
            <footer>
              <button onClick={() => select(b.id)}>Open workspace</button>
              <button
                className="icon"
                onClick={() => edit(b)}
                aria-label={"Edit " + b.name}
              >
                <Pencil />
              </button>
              <button
                className="icon"
                aria-label={"Delete " + b.name}
                disabled={action.busy}
                onClick={() => {
                  if (
                    confirm(
                      "Delete this knowledge base and all of its documents and chats?",
                    )
                  )
                    void action.run(() =>
                      api("/api/knowledge-bases/" + b.id, json("DELETE")),
                    );
                }}
              >
                <Trash2 />
              </button>
            </footer>
          </article>
        ))}
      </div>
      {!bases.length && (
        <div className="empty">
          <BookOpen />
          <h2>No knowledge bases yet</h2>
          <p>Create a base to start collecting documents.</p>
        </div>
      )}
    </section>
  );
}
export function ChunkPreview({ doc, close }: { doc: Doc; close: () => void }) {
  const [page, setPage] = useState(0);
  const chunks = useQuery({
    queryKey: ["chunks", doc.id, page],
    queryFn: () =>
      api<
        {
          id: string;
          chunkIndex: number;
          pageNumber?: number;
          lineStart?: number;
          lineEnd?: number;
          heading?: string;
          content: string;
        }[]
      >("/api/documents/" + doc.id + "/chunks?page=" + page + "&size=10"),
  });
  return (
    <Dialog title={doc.originalFilename} close={close}>
      <p>
        {doc.status} · {doc.chunkCount} chunks
      </p>
      <Notice error={chunks.error} />
      {chunks.isLoading && <p>Loading chunks…</p>}
      {chunks.data?.map((c) => (
        <details key={c.id}>
          <summary>
            Chunk {c.chunkIndex}
            {c.pageNumber ? " · Page " + c.pageNumber : ""}
            {c.lineStart ? " / Lines " + c.lineStart + "-" + c.lineEnd : ""}
            {c.heading ? " / " + c.heading : ""}
          </summary>
          <pre>{c.content}</pre>
        </details>
      ))}
      <footer>
        <button disabled={!page} onClick={() => setPage(page - 1)}>
          Previous
        </button>
        <button
          disabled={(page + 1) * 10 >= doc.chunkCount}
          onClick={() => setPage(page + 1)}
        >
          Next
        </button>
      </footer>
    </Dialog>
  );
}
export function Library({
  kb,
  docs,
  upload,
  importRepo,
}: {
  kb: string;
  docs: Doc[];
  upload: () => void;
  importRepo: () => void;
}) {
  const client = useQueryClient(),
    action = useAction(() => void client.invalidateQueries());
  const [preview, setPreview] = useState<Doc>();
  const repos = useQuery({
    queryKey: ["repositories", kb],
    queryFn: () => api<Repo[]>("/api/knowledge-bases/" + kb + "/repositories"),
    refetchInterval: 4000,
  });
  return (
    <section className="page">
      <div className="heading">
        <div>
          <h1>Source library</h1>
          <p>Manage the documents and repositories available to this base.</p>
        </div>
      </div>
      <Notice error={action.error || repos.error} />
      <section className="panel">
        <header>
          <h2>
            <FileText />
            Documents <small>{docs.length}</small>
          </h2>
          <button onClick={upload}>
            <Upload />
            Upload
          </button>
        </header>
        {!docs.length && (
          <p className="muted">Upload a document to build your index.</p>
        )}
        {docs.map((d) => (
          <div className="item" key={d.id}>
            <FileText />
            <div className="grow">
              <button className="text-button" onClick={() => setPreview(d)}>
                {d.originalFilename}
              </button>
              <small>
                {d.status} · {d.chunkCount} chunks
                {d.errorMessage ? " · " + d.errorMessage : ""}
              </small>
            </div>
            <button
              className="icon"
              disabled={action.busy || d.status === "PROCESSING"}
              aria-label={"Reindex " + d.originalFilename}
              onClick={() =>
                void action.run(() =>
                  api(
                    "/api/documents/" +
                      d.id +
                      "/" +
                      (d.status === "FAILED" ? "retry" : "reindex"),
                    json("POST"),
                  ),
                )
              }
            >
              <RefreshCw />
            </button>
            <button
              className="icon"
              aria-label={"Delete " + d.originalFilename}
              disabled={action.busy}
              onClick={() => {
                if (confirm("Delete this document and its index?"))
                  void action.run(() =>
                    api("/api/documents/" + d.id, json("DELETE")),
                  );
              }}
            >
              <Trash2 />
            </button>
          </div>
        ))}
      </section>
      <section className="panel">
        <header>
          <h2>
            <GitBranch />
            Repositories
          </h2>
          <button onClick={importRepo}>
            <Github />
            Import
          </button>
        </header>
        {repos.isLoading ? (
          <p>Loading repositories…</p>
        ) : (
          !repos.data?.length && (
            <p className="muted">
              Connect an authorized public GitHub repository.
            </p>
          )
        )}
        {repos.data?.map((r) => (
          <div className="item" key={r.id}>
            <Github />
            <div className="grow">
              <strong>{r.url.replace("https://github.com/", "")}</strong>
              <small>
                {r.branch} · {r.status} {r.lastCommitSha?.slice(0, 7)}{" "}
                {r.errorMessage}
              </small>
            </div>
            <button
              disabled={action.busy}
              onClick={() =>
                void action.run(() =>
                  api("/api/repositories/" + r.id + "/sync", json("POST")),
                )
              }
            >
              <RefreshCw />
              Sync
            </button>
            <button
              className="icon"
              disabled={action.busy}
              aria-label="Remove repository"
              onClick={() => {
                if (confirm("Remove this repository and its imported files?"))
                  void action.run(() =>
                    api("/api/repositories/" + r.id, json("DELETE")),
                  );
              }}
            >
              <Trash2 />
            </button>
          </div>
        ))}
      </section>
      {preview && (
        <ChunkPreview doc={preview} close={() => setPreview(undefined)} />
      )}
    </section>
  );
}
