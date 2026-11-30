# Reader budget

The Larch reader shares a budget of 24 outstanding segment reads across all worker threads. A request that finds the budget exhausted waits in a FIFO queue. A permit returns when the segment is delivered or the read is canceled.
