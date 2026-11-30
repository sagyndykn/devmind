# Bucket drain

The Saffron balancer marks a bucket as draining before migration. Existing readers finish against their original owner. New readers follow the destination pointer only after the destination acknowledges receipt of every segment.
