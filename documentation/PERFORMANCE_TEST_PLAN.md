# Performance and reliability acceptance

Run `mvn -B clean verify` from backend on Java 21. The suite includes:

- A 100,000-revision simulation for each of 1, 4, 8, 16, 32 and 64 concurrent gateway workers. Gateway timings exclude database round trips and content transfer.
- Engine dispatch with 1, 4, 8, 16, 32 and 64 workers, using a barrier to prove that the configured workers can be in flight together, with one gateway write per revision.
- H2 aggregation over 100,000 simulated revisions plus overlapping and unresolved entries, exercising all chart periods and repository ETA.
- Injected pre-write timeouts, post-write timeouts with both delivered and undelivered writes, checksum mismatch, overlap blocking and skip behavior, plus restart from persisted in-progress work with the ownership guard.

The job size cap remains 10,000 revisions. For sustained nonproduction testing, use multiple approved manifests, representative sizes and renditions, and each worker setting under the intended API pacing. Capture verified bytes/sec, request latency, error and retry counts, heap, DB connection acquisition, SQL plans and repository-side utilization. Agree on stop thresholds with the service owners before increasing load. The synthetic results do not predict WCC, OCI, or Oracle production throughput.
