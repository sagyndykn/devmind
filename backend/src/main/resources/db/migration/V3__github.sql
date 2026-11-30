CREATE TABLE github_repositories (
    id uuid PRIMARY KEY,
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_bases ON DELETE CASCADE,
    url text NOT NULL,
    branch text NOT NULL,
    status text NOT NULL CHECK (status IN ('QUEUED','FETCHING','INDEXING','SYNCED','FAILED')),
    last_commit_sha text,
    pending_commit_sha text,
    error_message text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (knowledge_base_id, url, branch)
);
ALTER TABLE documents ADD CONSTRAINT documents_repository_fk
    FOREIGN KEY (repository_id) REFERENCES github_repositories ON DELETE CASCADE;
CREATE INDEX github_worker_idx ON github_repositories(status, updated_at);
