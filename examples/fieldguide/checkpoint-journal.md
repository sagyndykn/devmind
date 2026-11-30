# Checkpoint journal

The Indigo journal stores a monotonically increasing sequence number for each partition. A worker writes its checkpoint only after the sink acknowledges the output batch. On recovery the worker resumes at the first sequence after the stored checkpoint.
