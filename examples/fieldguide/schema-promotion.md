# Schema promotion

The Flint registry stages new schemas under a candidate alias. Promotion to the stable alias requires two independent compatibility checks, one for old readers and one for old writers. A failed check leaves the stable alias unchanged.
