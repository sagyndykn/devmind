import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Activity, Search } from "lucide-react";
import { api, json, type Health, type Source, type Strategy } from "./api";
import { Notice, Sources, StrategySelect, useAction } from "./ui";
export function SearchPage({
  kb,
  strategy,
  change,
}: {
  kb: string;
  strategy: Strategy;
  change: (s: Strategy) => void;
}) {
  const [question, setQuestion] = useState(""),
    [topK, limit] = useState(5),
    [results, show] = useState<{
      sources: Source[];
      retrievalTimeMs: number;
    }>();
  const action = useAction();
  return (
    <section className="page">
      <h1>Search playground</h1>
      <p>Explore passages in the selected knowledge base.</p>
      <form
        className="panel"
        onSubmit={(e) => {
          e.preventDefault();
          show(undefined);
          void action.run(async () =>
            show(
              await api(
                "/api/search",
                json("POST", { knowledgeBaseId: kb, question, topK, strategy }),
              ),
            ),
          );
        }}
      >
        <label>
          Search query
          <input
            required
            maxLength={4000}
            value={question}
            placeholder="Search indexed knowledge…"
            onChange={(e) => setQuestion(e.target.value)}
          />
        </label>
        <div className="settings-row">
          <StrategySelect value={strategy} change={change} />
          <label className="inline">
            Results
            <input
              type="number"
              min="1"
              max="20"
              value={topK}
              onChange={(e) => limit(e.currentTarget.valueAsNumber)}
            />
          </label>
          <button
            className="primary"
            disabled={!question.trim() || action.busy}
          >
            <Search />
            {action.busy ? "Searching…" : "Search"}
          </button>
        </div>
      </form>
      <Notice error={action.error} />
      {results && (
        <>
          <p>
            {results.sources.length} results · {results.retrievalTimeMs} ms
          </p>
          <Sources items={results.sources} />
        </>
      )}
    </section>
  );
}
export function Settings({
  health,
  theme,
  toggle,
}: {
  health?: Health;
  theme: string;
  toggle: () => void;
}) {
  return (
    <section className="page">
      <h1>Settings</h1>
      <div className="panel">
        <h2>Appearance</h2>
        <div className="item">
          <div className="grow">
            <strong>Workspace theme</strong>
            <small>Saved in this browser</small>
          </div>
          <button onClick={toggle}>
            {theme === "dark" ? "Use light theme" : "Use dark theme"}
          </button>
        </div>
      </div>
      <div className="panel">
        <h2>
          <Activity /> System health
        </h2>
        <div className="item">
          <strong className="grow">Backend</strong>
          {health?.status || "Unavailable"}
        </div>
        {Object.entries(health?.components ?? {}).map(([name, c]) => (
          <div className="item" key={name}>
            <div className="grow">
              <strong>{name}</strong>
              {c.details &&
                Object.entries(c.details)
                  .filter(([k]) => /model/i.test(k))
                  .map(([k, v]) => (
                    <small key={k}>
                      {k} · {String(v)}
                    </small>
                  ))}
            </div>
            <span>{c.status}</span>
          </div>
        ))}
      </div>
    </section>
  );
}
interface Run {
  id: string;
  createdAt: string;
  caseCount: number;
  strategies: {
    strategy: string;
    recallAt5: number;
    precisionAt5: number;
    mrr: number;
    retrievalP95Ms: number;
    citationValidity: number | null;
  }[];
}
export function Evaluation() {
  const runs = useQuery({
    queryKey: ["evaluations"],
    queryFn: () => api<Run[]>("/api/evaluation/results"),
  });
  return (
    <section className="page">
      <h1>Retrieval evaluation</h1>
      <p>Compare measured retrieval quality and latency.</p>
      <Notice error={runs.error} />
      {runs.isLoading && <p>Loading evaluations…</p>}
      {runs.data?.length === 0 && (
        <div className="empty">
          <Activity />
          <h2>No evaluation runs</h2>
          <p>Run the evaluation CLI to publish measured results.</p>
        </div>
      )}
      {runs.data?.map((r) => (
        <article className="panel table-wrap" key={r.id}>
          <h2>{new Date(r.createdAt).toLocaleString()}</h2>
          <p>{r.caseCount} labeled questions</p>
          <table>
            <thead>
              <tr>
                {[
                  "Strategy",
                  "Recall@5",
                  "Precision@5",
                  "MRR",
                  "p95 (ms)",
                  "Valid citations",
                ].map((h) => (
                  <th key={h}>{h}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {r.strategies.map((s) => (
                <tr key={s.strategy}>
                  <td>{s.strategy}</td>
                  {[
                    s.recallAt5,
                    s.precisionAt5,
                    s.mrr,
                    s.retrievalP95Ms,
                    s.citationValidity,
                  ].map((v, i) => (
                    <td key={i}>{v?.toFixed(2) ?? "—"}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </article>
      ))}
    </section>
  );
}
