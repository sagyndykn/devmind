export type Strategy = "HYBRID" | "VECTOR" | "KEYWORD";
export interface Base {
  id: string;
  name: string;
  description: string;
  documentCount: number;
  chunkCount: number;
}
export interface Doc {
  id: string;
  originalFilename: string;
  status: string;
  chunkCount: number;
  fileSize: number;
  errorMessage?: string;
  sourceType: string;
}
export interface Repo {
  id: string;
  url: string;
  branch: string;
  status: string;
  lastCommitSha?: string;
  errorMessage?: string;
}
export interface Session {
  id: string;
  title: string;
}
export interface Source {
  chunkId: string;
  documentName: string;
  chunkIndex: number;
  content: string;
  page?: number;
  score: number;
  sourceUrl?: string;
  citationId?: number;
}
export interface Message {
  id: string;
  role: string;
  content: string;
  sources?: Source[];
}
export interface Answer {
  answer: string;
  sources: Source[];
  retrievalTimeMs: number;
  totalTimeMs: number;
}
export interface Health {
  status: string;
  components?: Record<
    string,
    { status: string; details?: Record<string, unknown> }
  >;
}
export function json(method: string, body?: unknown): RequestInit {
  return {
    method,
    headers: { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  };
}
async function check(response: Response) {
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new Error(
      problem.detail ||
        problem.message ||
        `Request failed (HTTP ${response.status}).`,
    );
  }
  return response;
}
export async function api<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await check(await fetch(url, init));
  const content = await response.text();
  return (content ? JSON.parse(content) : undefined) as T;
}
export async function health(): Promise<Health> {
  const response = await fetch("/actuator/health");
  if (response.status !== 503) await check(response);
  return response.json();
}
/** Fetch subsequent pages only when the API's default first page is full. */
export async function list<T>(url: string, signal: AbortSignal, paging: "page" | "offset" = "page", size = 100): Promise<T[]> {
  const rows = await api<T[]>(url, {signal});
  let received = rows.length;
  let page = 1;
  const separator = url.includes("?") ? "&" : "?";
  while (received === size) {
    const next = paging === "page" ? "page=" + page + "&size=" + size : "offset=" + rows.length + "&limit=" + size;
    const batch = await api<T[]>(url + separator + next, {signal});
    rows.push(...batch);
    received = batch.length;
    page++;
  }
  return rows;
}
export async function streamAnswer(
  session: string,
  body: unknown,
  signal: AbortSignal,
  onToken: (token: string) => void,
  onSources: (sources: Source[]) => void,
): Promise<Answer> {
  const response = await check(
    await fetch(`/api/chat/sessions/${session}/messages/stream`, {
      ...json("POST", body),
      signal,
      headers: {
        "Content-Type": "application/json",
        Accept: "text/event-stream",
      },
    }),
  );
  if (!response.body)
    throw new Error("This browser cannot read the answer stream.");
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      buffer += decoder.decode(value, { stream: !done });
      let boundary;
      while ((boundary = /\r?\n\r?\n/.exec(buffer))) {
        const lines = buffer.slice(0, boundary.index).split(/\r?\n/);
        buffer = buffer.slice(boundary.index + boundary[0].length);
        const event = lines
          .find((line) => line.startsWith("event:"))
          ?.slice(6)
          .trim();
        const data = lines
          .filter((line) => line.startsWith("data:"))
          .map((line) => line.slice(5).trimStart())
          .join("\n");
        if (!event || !data) continue;
        const payload = JSON.parse(data);
        if (event === "token") onToken(payload.text);
        if (event === "sources") onSources(payload);
        if (event === "error")
          throw new Error(payload.detail || "Generation failed.");
        if (event === "done") return payload;
      }
      if (done)
        throw new Error("The connection closed before the answer completed.");
    }
  } finally {
    await reader.cancel().catch(() => undefined);
    reader.releaseLock();
  }
}
export function errorText(reason: unknown) {
  return reason instanceof Error ? reason.message : "The request failed.";
}
