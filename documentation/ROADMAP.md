# Delivery status and release gates

## Implemented in source
Foundation, Oracle scripts, local demo, WCC discovery/migration client, date-range manifest, bounded persistent JDBC execution, status tracking, read-only reconciliation, job event history, automatic pre-write retries, dashboard and CSV export. Primary SHA-256 comparison and UTC write window added. Local role keys, mutation audit, SMTP outbox, rolling throughput/ETA, Excel reports and expected web/alternate plus listed attachment integrity added. Tests included.

## Verification required
Build backend and frontend; run test suite; exercise demo workflow; execute Oracle DDL on a disposable dedicated schema; verify SQL compatibility with installed Oracle version; test REST contract against non-production WCC. Compare reported size and bucket against independent content retrieval and verify all expected renditions. Confirm search counts and historical revision coverage.

## Remaining enterprise features
Independent direct OCI verification, independent core inventory, previews/thumbnails/DAM and all-rendition coverage, approved enterprise SSO and immutable per-person audit, OAuth token lifecycle, per-job scheduling, SMTP integration verification, enterprise reporting, true unique repository-wide progress/reclaimed capacity, scalable checkpointed discovery and multi-instance execution. The current design uses a single instance and capped pilot jobs. Benchmark against Oracle's supported migration tool; obtain production approval and tested recovery runbook before full migration.

Do not mark production-ready on source code completion alone.
