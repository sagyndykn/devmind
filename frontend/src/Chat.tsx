import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ArrowUp,
  Check,
  Copy,
  Database,
  FileText,
  FolderPlus,
  GitBranch,
  Layers,
  ListTree,
  MessageSquare,
  RefreshCw,
  Search,
  Square,
  Terminal,
  Upload,
} from "lucide-react";
import {
  api,
  errorText,
  json,
  list,
  streamAnswer,
  type Base,
  type Message,
  type Session,
  type Source,
  type Strategy,
} from "./api";
import { Notice, Sources, StrategySelect } from "./ui";

const MessageBody = lazy(() => import("./MessageBody"));

function IndexArt() {
  return (
    <div aria-hidden="true" className="index-art">
      <div className="paper rear" />
      <div className="paper middle" />
      <div className="paper top">
        <Terminal size={24} />
        <i />
        <i />
        <i />
      </div>
      <span className="orbit one" />
      <span className="orbit two" />
    </div>
  );
}
function CopyAnswer({ value }: { value: string }) {
  const [copied, setCopied] = useState(false),
    [error, setError] = useState("");
  return (
    <>
      <button
        className="subtle"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(value);
            setCopied(true);
          } catch {
            setError("Clipboard unavailable. Select the answer to copy it.");
          }
        }}
      >
        {copied ? <Check /> : <Copy />}
        {copied ? "Copied" : "Copy"}
      </button>
      {error && <small role="status">{error}</small>}
    </>
  );
}
interface Props {
  base?: Base;
  session?: Session;
  strategy: Strategy;
  changeStrategy: (s: Strategy) => void;
  openSession: (s: string) => void;
  create: () => void;
  upload: () => void;
  importRepo: () => void;
  search: () => void;
}
export default function Chat({
  base,
  session,
  strategy,
  changeStrategy,
  openSession,
  create,
  upload,
  importRepo,
  search,
}: Props) {
  const client = useQueryClient();
  const [question, setQuestion] = useState(""),
    [pending, setPending] = useState(""),
    [answer, setAnswer] = useState(""),
    [sources, setSources] = useState<Source[]>([]),
    [failure, setFailure] = useState(""),
    [busy, setBusy] = useState(false);
  const activeSession = useRef(session?.id),
    controller = useRef<AbortController>(),
    end = useRef<HTMLDivElement>(null);
  const messages = useQuery({
    queryKey: ["messages", session?.id],
    queryFn: ({signal}) =>
      list<Message>("/api/chat/sessions/" + session!.id + "/messages",signal,"offset",200),
    enabled: !!session,
  });
  useEffect(() => () => controller.current?.abort(), []);
  useEffect(() => {
    end.current?.scrollIntoView?.({ block: "nearest" });
  }, [answer, messages.data]);
  async function send(text: string) {
    if (!base || busy || !text.trim()) return;
    const input = text.trim(),
      abort = new AbortController();
    controller.current = abort;
    setBusy(true);
    setPending(input);
    setQuestion("");
    setAnswer("");
    setSources([]);
    setFailure("");
    try {
      if (!activeSession.current) {
        const row = await api<Session>("/api/chat/sessions", {
          ...json("POST", {
            knowledgeBaseId: base.id,
            title: input.slice(0, 80),
          }),
          signal: abort.signal,
        });
        activeSession.current = row.id;
      }
      const id = activeSession.current;
      const done = await streamAnswer(
        id,
        { question: input, topK: 5, strategy },
        abort.signal,
        (token) => setAnswer((text) => text + token),
        setSources,
      );
      setAnswer(done.answer);
      setSources(done.sources);
      await client.invalidateQueries({ queryKey: ["sessions", base.id] });
      await client.invalidateQueries({ queryKey: ["messages", id] });
      openSession(id);
      setPending("");
    } catch (e) {
      setFailure(abort.signal.aborted ? "Generation stopped." : errorText(e));
      setAnswer("");
      setPending("");
      setQuestion(input);
      if (activeSession.current)
        void client.invalidateQueries({ queryKey: ["sessions", base.id] });
    } finally {
      setBusy(false);
    }
  }
  const rows = messages.data ?? [];
  const empty = !session && !pending;
  return (
    <div className="chat-page">
      <div className="chat-scroll">
        {empty ? (
          <div className="overview">
            <section className="hero">
              <div>
                <span className="eyebrow">
                  <span className="live-dot" />
                  KNOWLEDGE WORKSPACE
                </span>
                <h1>
                  {base
                    ? "Explore your knowledge."
                    : "Your knowledge workspace."}
                </h1>
                <p>
                  {base
                    ? "Ask questions, trace answers to their sources, and explore your technical documents."
                    : "Create a knowledge base to search your documents and ask questions with cited answers."}
                </p>
                {!base && (
                  <button className="hero-btn" onClick={create}>
                    <FolderPlus />
                    Create knowledge base
                  </button>
                )}
              </div>
              <IndexArt />
            </section>
            <div className="section-label">
              <h2>Workspace tools</h2>
            </div>
            <div className="tool-grid">
              {[
                {
                  Icon: Upload,
                  title: "Upload document",
                  detail: "PDF, Markdown, and text",
                  click: upload,
                },
                {
                  Icon: GitBranch,
                  title: "Import repository",
                  detail: "Index a GitHub codebase",
                  click: importRepo,
                },
                {
                  Icon: Search,
                  title: "Search sources",
                  detail: "Inspect relevant passages",
                  click: search,
                },
              ].map(({ Icon, title, detail, click }) => (
                <button
                  key={title}
                  className="tool-card"
                  onClick={base ? click : create}
                >
                  <span className="tool-icon">
                    <Icon />
                  </span>
                  <strong>{title}</strong>
                  <span>{detail}</span>
                </button>
              ))}
            </div>
            {base && (
              <div className="index-line">
                <Database size={16} />
                {base.name}
                <span>·</span>
                <FileText size={14} />
                {base.documentCount} documents<span>·</span>
                <ListTree size={14} />
                {base.chunkCount} chunks
              </div>
            )}
          </div>
        ) : (
          <section className="conversation">
            <h1>{session?.title || "New chat"}</h1>
            <Notice error={messages.error} />
            {messages.isLoading && <p role="status">Loading conversation…</p>}
            {rows.map((m, i) => (
              <article className={"message " + m.role.toLowerCase()} key={m.id}>
                <h3>
                  {m.role.toLowerCase() === "user" ? (
                    <MessageSquare />
                  ) : (
                    <Layers />
                  )}
                  {m.role.toLowerCase() === "user" ? "You" : "DevMind"}
                </h3>
                <Suspense fallback={<p>{m.content}</p>}>
                  <MessageBody text={m.content}/>
                </Suspense>
                {m.sources && <Sources items={m.sources} />}
                {m.role.toLowerCase() === "assistant" && (
                  <div className="row-actions">
                    <CopyAnswer value={m.content} />
                    {i === rows.length - 1 &&
                      rows[i - 1]?.role.toLowerCase() === "user" && (
                        <button
                          className="subtle"
                          disabled={busy}
                          onClick={() => void send(rows[i - 1].content)}
                        >
                          <RefreshCw />
                          Ask again
                        </button>
                      )}
                  </div>
                )}
              </article>
            ))}
            {pending && (
              <>
                <article className="message user">
                  <h3>
                    <MessageSquare />
                    You
                  </h3>
                  <p>{pending}</p>
                </article>
                <article className="message">
                  <h3>
                    <Layers />
                    DevMind
                  </h3>
                  {answer ? (
                    <Suspense fallback={<p>{answer}</p>}>
                      <MessageBody text={answer} streaming/>
                    </Suspense>
                  ) : (
                    <p role="status" className="muted">
                      Retrieving sources…
                    </p>
                  )}
                  <Sources items={sources} />
                </article>
              </>
            )}
            <div ref={end} />
          </section>
        )}
      </div>
      <div className="composer-wrap">
        <Notice error={failure ? new Error(failure) : undefined} />
        <form
          className="composer"
          onSubmit={(e) => {
            e.preventDefault();
            void send(question);
          }}
        >
          <textarea
            aria-label="Question"
            placeholder={
              base
                ? "Ask your knowledge base…"
                : "Create a knowledge base to ask a question…"
            }
            disabled={!base || busy}
            value={question}
            maxLength={4000}
            onChange={(e) => setQuestion(e.target.value)}
            onKeyDown={(e) => {
              if (
                e.key === "Enter" &&
                !e.shiftKey &&
                !e.nativeEvent.isComposing
              ) {
                e.preventDefault();
                void send(question);
              }
            }}
          />
          <div>
            <StrategySelect value={strategy} change={changeStrategy} />
            {busy ? (
              <button
                className="primary"
                type="button"
                onClick={() => controller.current?.abort()}
              >
                <Square />
                Stop generating
              </button>
            ) : (
              <button
                className="send"
                aria-label="Send question"
                disabled={!base || !question.trim()}
              >
                <ArrowUp />
              </button>
            )}
          </div>
        </form>
        <small className="composer-note">
          Answers are grounded in your selected knowledge base.
        </small>
      </div>
    </div>
  );
}
