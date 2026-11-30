import { useEffect, useState } from "react";
import { useLocation, useNavigate, useSearchParams } from "react-router-dom";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  BookOpen,
  ChartNoAxesColumn,
  ChevronRight,
  Database,
  Files,
  LayoutGrid,
  Menu,
  MessageSquare,
  Moon,
  Pencil,
  Plus,
  Search,
  Settings2,
  SquarePen,
  Sun,
  Trash2,
  X,
} from "lucide-react";
import Chat from "./Chat";
import {
  Bases,
  BaseForm,
  ChunkPreview,
  ImportDialog,
  Library,
  UploadDialog,
} from "./Library";
import { Evaluation, SearchPage, Settings } from "./Tools";
import {
  api,
  health,
  list,
  json,
  type Base,
  type Doc,
  type Session,
  type Strategy,
} from "./api";
import { Brand, Dialog, Notice, useAction } from "./ui";

const navigation = [
  { path: "/", name: "Chat workspace", Icon: MessageSquare },
  { path: "/bases", name: "Knowledge bases", Icon: Database },
  { path: "/library", name: "Source library", Icon: Files },
  { path: "/search", name: "Search playground", Icon: Search },
  { path: "/evaluation", name: "Evaluation", Icon: ChartNoAxesColumn },
];
export default function App() {
  const client = useQueryClient(),
    navigate = useNavigate(),
    { pathname } = useLocation(),
    [params] = useSearchParams();
  const [dialog, setDialog] = useState(""),
    [editing, setEditing] = useState<Base>(),
    [drawer, showDrawer] = useState(false);
  const [preview, setPreview] = useState<Doc>();
  const [draftNumber, setDraftNumber] = useState(0);
  const [theme, setTheme] = useState(
    () => localStorage.getItem("devmind-theme") || "light",
  );
  const [strategy, changeStrategy] = useState<Strategy>("HYBRID"),
    [rename, setRename] = useState("");
  const bases = useQuery({
    queryKey: ["bases"],
    queryFn: ({signal}) => list<Base>("/api/knowledge-bases",signal),
    refetchInterval: 5000,
  });
  const selected = params.get("base") || localStorage.getItem("devmind-base"),
    base = bases.data?.find((b) => b.id === selected) || bases.data?.[0],
    kb = base?.id;
  const docs = useQuery({
    queryKey: ["documents", kb],
    enabled: !!kb,
    queryFn: ({signal}) => list<Doc>("/api/knowledge-bases/" + kb + "/documents",signal),
    refetchInterval: 3500,
  });
  const sessions = useQuery({
    queryKey: ["sessions", kb],
    enabled: !!kb,
    queryFn: ({signal}) => list<Session>("/api/chat/sessions?knowledgeBaseId=" + kb,signal,"offset"),
  });
  const system = useQuery({
    queryKey: ["health"],
    queryFn: health,
    refetchInterval: 15000,
  });
  const sid = params.get("session"),
    session = sessions.data?.find((s) => s.id === sid);
  const action = useAction(() => void client.invalidateQueries());
  const page = navigation.find((n) => n.path === pathname)?.name || "Settings";
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    localStorage.setItem("devmind-theme", theme);
  }, [theme]);
  function go(path: string, baseId = kb, chat?: string) {
    const q = new URLSearchParams();
    if (baseId) {
      q.set("base", baseId);
      localStorage.setItem("devmind-base", baseId);
    }
    if (chat) q.set("session", chat);
    navigate(path + (q.size ? "?" + q : ""));
    showDrawer(false);
  }
  function create() {
    setEditing(undefined);
    setDialog("base");
  }
  const toggle = () => setTheme(theme === "light" ? "dark" : "light");
  const saved = () => void client.invalidateQueries();
  return (
    <div className="shell">
      {drawer && (
        <button
          className="scrim"
          aria-label="Close navigation"
          onClick={() => showDrawer(false)}
        />
      )}
      <aside className={"rail " + (drawer ? "open" : "")}>
        <div className="rail-top">
          <Brand />
          <button
            className="icon mobile"
            aria-label="Close menu"
            onClick={() => showDrawer(false)}
          >
            <X />
          </button>
        </div>
        <button className="new-chat" onClick={() => { setDraftNumber(n => n + 1); go("/") }}>
          <SquarePen />
          New chat
        </button>
        <div className="rail-label">Workspace</div>
        <nav>
          {navigation.map(({ path, name, Icon }) => (
            <button
              key={path}
              aria-current={pathname === path ? "page" : undefined}
              className={pathname === path ? "selected" : ""}
              onClick={() => go(path)}
            >
              <Icon />
              {name}
            </button>
          ))}
        </nav>
        <div className="rail-label">
          Knowledge bases
          <button
            className="icon"
            aria-label="Create a knowledge base"
            onClick={create}
          >
            <Plus />
          </button>
        </div>
        <div className="rail-list">
          {bases.data?.map((b) => (
            <button
              key={b.id}
              className={b.id === kb ? "current-base" : ""}
              onClick={() => go("/", b.id)}
            >
              <BookOpen />
              {b.name}
            </button>
          ))}
          {bases.isSuccess && !kb && <small>No bases yet</small>}
        </div>
        {!!docs.data?.length && <>
          <div className="rail-label">Documents</div>
          <div className="rail-list">{docs.data.slice(0,3).map(doc =>
            <button key={doc.id} onClick={() => {setPreview(doc); showDrawer(false)}}><Files/>{doc.originalFilename}</button>
          )}</div>
        </>}
        <div className="rail-label">Recent chats</div>
        <div className="rail-list chats">
          {sessions.data?.map((s) => (
            <button
              key={s.id}
              className={sid === s.id ? "current-base" : ""}
              onClick={() => go("/", kb, s.id)}
            >
              <MessageSquare />
              {s.title}
            </button>
          ))}
          {!sessions.data?.length && <small>No recent chats</small>}
        </div>
        <div className="rail-bottom">
          <button onClick={() => go("/settings")}>
            <Settings2 />
            Settings
          </button>
          <div>
            <span className="avatar">D</span>
            <div>
              <strong>Local workspace</strong>
              <small>Personal environment</small>
            </div>
          </div>
        </div>
      </aside>
      <main>
        <header className="topbar">
          <button
            className="icon mobile"
            aria-label="Open menu"
            onClick={() => showDrawer(true)}
          >
            <Menu />
          </button>
          <div className="crumb">
            <LayoutGrid />
            <span>Workspace</span>
            <ChevronRight />
            <b>{page}</b>
          </div>
          <div className="toolbar">
            <button className="health" onClick={() => go("/settings")}>
              <span
                className={
                  "live-dot " + (system.data?.status === "UP" ? "" : "offline")
                }
              />
              {system.isLoading
                ? "Checking"
                : system.data?.status === "UP"
                  ? "Online"
                  : "Unavailable"}
            </button>
            <button className="icon" onClick={toggle} aria-label="Toggle theme">
              {theme === "light" ? <Moon /> : <Sun />}
            </button>
          </div>
        </header>
        <div className="scope">
          <span>
            <Database />
            Knowledge base
          </span>
          <select
            aria-label="Selected knowledge base"
            value={kb || ""}
            disabled={!kb}
            onChange={(e) => go(pathname, e.target.value)}
          >
            {!kb && <option value="">Select a base</option>}
            {bases.data?.map((b) => (
              <option key={b.id} value={b.id}>
                {b.name}
              </option>
            ))}
          </select>
          {session && pathname === "/" && (
            <div className="toolbar">
              <button
                className="icon"
                aria-label="Rename chat"
                onClick={() => {
                  setRename(session.title);
                  setDialog("rename");
                }}
              >
                <Pencil />
              </button>
              <button
                className="icon"
                aria-label="Delete chat"
                onClick={() => {
                  if (confirm("Delete this conversation?"))
                    void action.run(async () => {
                      await api(
                        "/api/chat/sessions/" + session.id,
                        json("DELETE"),
                      );
                      go("/");
                    });
                }}
              >
                <Trash2 />
              </button>
            </div>
          )}
        </div>
        <Notice
          error={action.error || bases.error || docs.error || sessions.error}
        />
        {bases.isPending ? (
          <div className="page" role="status">
            Loading workspace…
          </div>
        ) : pathname === "/bases" ? (
          <Bases
            bases={bases.data || []}
            create={create}
            select={(id) => go("/", id)}
            edit={(b) => {
              setEditing(b);
              setDialog("base");
            }}
          />
        ) : pathname === "/settings" ? (
          <Settings theme={theme} toggle={toggle} health={system.data} />
        ) : pathname === "/evaluation" ? (
          <Evaluation />
        ) : (pathname === "/search" || pathname === "/library") && !kb ? (
          <div className="empty">
            <Database />
            <h1>Select a knowledge base</h1>
            <button className="primary" onClick={create}>
              Create knowledge base
            </button>
          </div>
        ) : pathname === "/library" ? (
          <Library
            key={kb}
            kb={kb!}
            docs={docs.data ?? []}
            upload={() => setDialog("upload")}
            importRepo={() => setDialog("repo")}
          />
        ) : pathname === "/search" ? (
          <SearchPage
            key={kb}
            kb={kb!}
            strategy={strategy}
            change={changeStrategy}
          />
        ) : sid && sessions.isLoading ? (
          <p role="status" className="page">
            Opening conversation…
          </p>
        ) : (
          <Chat
            key={[kb,sid,draftNumber].join("/")}
            base={base}
            session={session}
            strategy={strategy}
            changeStrategy={changeStrategy}
            create={create}
            upload={() => setDialog("upload")}
            importRepo={() => setDialog("repo")}
            search={() => go("/search")}
            openSession={(id) => go("/", kb, id)}
          />
        )}
      </main>
      {preview && <ChunkPreview doc={preview} close={() => setPreview(undefined)}/>}
      {dialog === "base" && (
        <BaseForm
          base={editing}
          close={() => setDialog("")}
          onSave={(id) => {
            saved();
            go("/", id);
          }}
        />
      )}
      {dialog === "upload" && kb && (
        <UploadDialog
          kb={kb}
          close={() => setDialog("")}
          onSave={() => {
            saved();
            go("/library");
          }}
        />
      )}
      {dialog === "repo" && kb && (
        <ImportDialog
          kb={kb}
          close={() => setDialog("")}
          onSave={() => {
            saved();
            go("/library");
          }}
        />
      )}
      {dialog === "rename" && session && (
        <Dialog title="Rename chat" close={() => setDialog("")}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void action.run(async () => {
                await api(
                  "/api/chat/sessions/" + session.id,
                  json("PATCH", { title: rename.trim() }),
                );
                setDialog("");
              });
            }}
          >
            <label>
              Conversation title
              <input
                required
                value={rename}
                maxLength={120}
                onChange={(e) => setRename(e.target.value)}
              />
            </label>
            <Notice error={action.error} />
            <footer>
              <button
                className="primary"
                disabled={!rename.trim() || action.busy}
              >
                Save
              </button>
            </footer>
          </form>
        </Dialog>
      )}
    </div>
  );
}
