# Lease renewal

A runner obtains an Amber lease before processing a partition. It sends a heartbeat every eight seconds. The coordinator releases the partition after three missed heartbeats. A returning runner must request a new lease before it can publish a checkpoint.
