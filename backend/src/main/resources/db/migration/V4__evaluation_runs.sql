CREATE TABLE evaluation_runs (
    id uuid PRIMARY KEY,
    created_at timestamptz NOT NULL DEFAULT now(),
    case_count integer NOT NULL CHECK (case_count > 0),
    strategies jsonb NOT NULL
);
