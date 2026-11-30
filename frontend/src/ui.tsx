import { useEffect, useRef, useState, type ReactNode } from "react";
import {
  BookOpen,
  ChevronDown,
  ExternalLink,
  FileText,
  Layers3,
  X,
} from "lucide-react";
import { type Source, type Strategy, errorText } from "./api";

export function Brand() {
  return (
    <span className="brand">
      <span className="brand-mark">
        <Layers3 size={23} />
      </span>
      DevMind
    </span>
  );
}
export function Dialog({
  title,
  children,
  close,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const modal = ref.current!;
    modal.showModal();
    return () => modal.close();
  }, []);
  return (
    <dialog ref={ref} onCancel={close} aria-label={title}>
      <header>
        <h2>{title}</h2>
        <button className="icon" aria-label="Close dialog" onClick={close}>
          <X />
        </button>
      </header>
      {children}
    </dialog>
  );
}
export function Notice({ error }: { error: unknown }) {
  return error ? (
    <div className="notice" role="alert">
      {errorText(error)}
    </div>
  ) : null;
}
export function StrategySelect({
  value,
  change,
}: {
  value: Strategy;
  change: (value: Strategy) => void;
}) {
  return (
    <span className="strategy">
      <Layers3 size={15} />
      <select
        aria-label="Retrieval strategy"
        value={value}
        onChange={(e) => change(e.target.value as Strategy)}
      >
        <option value="HYBRID">Hybrid search</option>
        <option value="KEYWORD">Keyword search</option>
        <option value="VECTOR">Vector search</option>
      </select>
    </span>
  );
}
export function Sources({ items }: { items: Source[] }) {
  if (!items.length) return null;
  return (
    <section className="sources">
      <h3>
        <BookOpen size={15} /> Sources <small>{items.length}</small>
      </h3>
      {items.map((s, i) => (
        <details key={s.chunkId}>
          <summary>
            <FileText size={16} />
            <b>
              [{s.citationId ?? i + 1}] {s.documentName}
            </b>
            <span>
              {s.page ? "p. " + s.page + " · " : ""}chunk {s.chunkIndex}
            </span>
            <ChevronDown size={15} />
          </summary>
          <div className="source-body">
            <p>{s.content}</p>
            <small>Relevance {s.score.toFixed(3)}</small>
            {s.sourceUrl?.startsWith("https://github.com/") && (
              <a href={s.sourceUrl} target="_blank" rel="noreferrer">
                Open source <ExternalLink size={13} />
              </a>
            )}
          </div>
        </details>
      ))}
    </section>
  );
}
export function useAction(done?: () => void) {
  const [error, setError] = useState<unknown>();
  const [busy, setBusy] = useState(false);
  async function run(task: () => Promise<unknown>) {
    setBusy(true);
    setError(undefined);
    try {
      await task();
      done?.();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  return { error, busy, run };
}
