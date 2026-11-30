CREATE TABLE repository_paths (
    repository_id uuid NOT NULL REFERENCES github_repositories ON DELETE CASCADE,
    source_path text NOT NULL,
    document_id uuid NOT NULL REFERENCES documents ON DELETE CASCADE,
    source_url text NOT NULL,
    PRIMARY KEY(repository_id, source_path)
);
