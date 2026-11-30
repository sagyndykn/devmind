# Watcher reconnect

The Moss watcher records the last delivered revision in its local cursor. A reconnect asks for the next revision. If retention has already discarded that revision, the client fetches a full snapshot before resuming incremental updates.
