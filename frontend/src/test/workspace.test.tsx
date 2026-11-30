import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { expect, it, vi } from "vitest";
import App from "../App";
import { UploadDialog } from "../Library";
import Chat from "../Chat";
import { Sources } from "../ui";
import { streamAnswer, type Base, type Source } from "../api";
const first: Base = {
  id: "a",
  name: "Runbooks",
  description: "",
  documentCount: 1,
  chunkCount: 2,
};
const second = { ...first, id: "b", name: "API manuals" };
const source: Source = {
  chunkId: "s1",
  documentName: "locks.md",
  chunkIndex: 3,
  content: "Lock contention is measured in milliseconds.",
  score: 0.87,
  page: 2,
};
const client = () =>
  new QueryClient({ defaultOptions: { queries: { retry: false } } });
it("loads bases and scopes the document and chat lists to the selected base", async () => {
  let finish: (r: Response) => void = () => {};
  const initial = new Promise<Response>((resolve) => {
    finish = resolve;
  });
  const fetcher = vi.fn(async (url: string) =>
    url === "/api/knowledge-bases"
      ? initial
      : Response.json(url === "/actuator/health" ? { status: "UP" } : []),
  );
  vi.stubGlobal("fetch", fetcher);
  render(
    <QueryClientProvider client={client()}>
      <MemoryRouter>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  expect(screen.getByRole("status")).toHaveTextContent("Loading workspace");
  finish(Response.json([first, second]));
  await screen.findByText("Explore your knowledge.");
  await userEvent.selectOptions(
    screen.getByLabelText("Selected knowledge base"),
    "b",
  );
  await waitFor(() =>
    expect(
      fetcher.mock.calls.some(
        ([url]) => url === "/api/knowledge-bases/b/documents",
      ),
    ).toBe(true),
  );
  expect(
    fetcher.mock.calls.some(
      ([url]) => url === "/api/chat/sessions?knowledgeBaseId=b",
    ),
  ).toBe(true);
});
it("sends multipart data to the chosen base and surfaces a duplicate error", async () => {
  const fetcher = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(
    async () =>
      Response.json({ detail: "Duplicate document." }, { status: 409 }),
  );
  vi.stubGlobal("fetch", fetcher);
  render(<UploadDialog kb="a" close={() => {}} onSave={() => {}} />);
  const file = new File(["# Locks"], "locks.md", { type: "text/markdown" });
  await userEvent.upload(screen.getByLabelText("Choose document"), file);
  await userEvent.click(screen.getByRole("button", { name: "Upload" }));
  expect(await screen.findByRole("alert")).toHaveTextContent(
    "Duplicate document.",
  );
  const [url, init] = fetcher.mock.calls[0];
  expect(url).toBe("/api/knowledge-bases/a/documents");
  expect((init?.body as FormData).get("file")).toBe(file);
});
it("expands a source with its backend-supplied page and passage", async () => {
  render(<Sources items={[source]} />);
  await userEvent.click(screen.getByText("[1] locks.md"));
  expect(screen.getByText(source.content)).toBeVisible();
  expect(screen.getByText("p. 2 · chunk 3")).toBeVisible();
});
it("creates a session, submits a question and displays streamed text before completion", async () => {
  const encoder = new TextEncoder();
  let sender: ReadableStreamDefaultController<Uint8Array>;
  const body = new ReadableStream<Uint8Array>({
    start(c) {
      sender = c;
    },
  });
  const requests: RequestInit[] = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    requests.push(init);
    return url.endsWith("/stream")
      ? new Response(body)
      : Response.json({ id: "chat1", title: "Locks" });
  });
  const opened = vi.fn();
  render(
    <QueryClientProvider client={client()}>
      <Chat
        base={first}
        strategy="HYBRID"
        changeStrategy={() => {}}
        openSession={opened}
        create={() => {}}
        upload={() => {}}
        importRepo={() => {}}
        search={() => {}}
      />
    </QueryClientProvider>,
  );
  fireEvent.change(screen.getByLabelText("Question"), {
    target: { value: "How are locks measured?" },
  });
  await userEvent.click(screen.getByRole("button", { name: "Send question" }));
  expect(await screen.findByRole("status")).toHaveTextContent(
    "Retrieving sources",
  );
  sender!.enqueue(
    encoder.encode('event: token\ndata: {"text":"Milliseconds [1]."}\n\n'),
  );
  expect(await screen.findByText("Milliseconds [1].")).toBeVisible();
  expect(screen.getByRole("button", { name: "Stop generating" })).toBeVisible();
  sender!.enqueue(
    encoder.encode(
      'event: done\ndata: {"answer":"Milliseconds [1].","sources":[]}\n\n',
    ),
  );
  await waitFor(() => expect(opened).toHaveBeenCalledWith("chat1"));
  expect(JSON.parse(String(requests[1].body))).toEqual({
    question: "How are locks measured?",
    strategy: "HYBRID",
    topK: 5,
  });
});
it("rejects interrupted streams and handles fragmented CRLF frames", async () => {
  const encoder = new TextEncoder();
  vi.stubGlobal(
    "fetch",
    () =>
      new Response(
        new ReadableStream({
          start(c) {
            for (const part of [
              "event: token\r",
              '\ndata: {"text":"Hi"}\r',
              "\n\r\n",
            ])
              c.enqueue(encoder.encode(part));
            c.close();
          },
        }),
      ),
  );
  const token = vi.fn();
  await expect(
    streamAnswer("id", {}, new AbortController().signal, token, () => {}),
  ).rejects.toThrow("before the answer completed");
  expect(token).toHaveBeenCalledWith("Hi");
});
