create table chat_sessions (
    id uuid primary key, knowledge_base_id uuid not null references knowledge_bases(id) on delete cascade,
    title varchar(200) not null, created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create index chat_sessions_kb on chat_sessions(knowledge_base_id, updated_at desc);
create table chat_messages (
    id uuid primary key, session_id uuid not null references chat_sessions(id) on delete cascade,
    role varchar(12) not null check (role in ('user','assistant')), content text not null,
    sequence bigint generated always as identity, created_at timestamptz not null default now()
);
create index chat_messages_session on chat_messages(session_id,sequence);
create table message_sources (
    id uuid primary key, message_id uuid not null references chat_messages(id) on delete cascade,
    citation integer not null, source jsonb not null, unique(message_id,citation)
);
