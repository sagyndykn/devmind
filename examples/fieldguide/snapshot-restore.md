# Snapshot restore

The Cedar restore procedure checks the manifest digest before unpacking any segment. A digest mismatch quarantines the snapshot. Only a fully verified manifest can replace the current read view.
