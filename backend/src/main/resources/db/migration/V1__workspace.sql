create table knowledge_bases (
  id uuid primary key, name varchar(120) not null, description varchar(2000) not null default '',
  revision bigint not null default 0, version bigint not null default 0,
  created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create table documents (
  id uuid primary key, knowledge_base_id uuid not null references knowledge_bases on delete cascade,
  original_filename text not null, content_type text not null, file_size bigint not null, checksum text not null,
  source_type text not null, source_url text, repository_id uuid, source_path text, blob_sha text,
  status text not null check(status in ('PENDING','PROCESSING','INDEXED','FAILED')),
  generation bigint not null default 1, chunk_count integer not null default 0, error_message text,
  indexed_at timestamptz, created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
  unique(knowledge_base_id,checksum), unique(repository_id,source_path)
);
create table document_payloads (
  document_id uuid primary key references documents on delete cascade, bytes bytea, storage_key text,
  check ((bytes is null) <> (storage_key is null))
);
create table document_chunks (
  id uuid primary key, document_id uuid not null references documents on delete cascade,
  knowledge_base_id uuid not null references knowledge_bases on delete cascade,
  chunk_index integer not null, page_number integer, heading text, line_start integer, line_end integer,
  content text not null, lexemes tsvector generated always as (to_tsvector('simple',content)) stored,
  unique(document_id,chunk_index)
);
create index chunks_scope on document_chunks(knowledge_base_id);
create index chunks_lexical on document_chunks using gin(lexemes);
-- Survives document deletion so external cleanup can be replayed.
create table indexing_jobs (
  id uuid primary key, document_id uuid not null unique, operation text not null, generation bigint not null,
  attempts int not null default 0, available_at timestamptz not null default now()
);
create index jobs_due on indexing_jobs(available_at);
create function on_document_deleted() returns trigger language plpgsql as $$
begin
  insert into indexing_jobs(id,document_id,operation,generation) values(gen_random_uuid(),old.id,'DELETE',old.generation+1)
  on conflict(document_id) do update set operation='DELETE',generation=excluded.generation,available_at=now(),attempts=0;
  update knowledge_bases set revision=revision+1,updated_at=now() where id=old.knowledge_base_id;
  return old;
end $$;
create trigger queue_document_cleanup after delete on documents for each row execute function on_document_deleted();
