# Roadmap and acceptance gates

## Phase 1: Foundation
Run backend integration tests and Angular build. Verify Oracle schema in a disposable development schema. Create a draft date range and confirm it persists after restart. No WCC calls.

## Phase 2: WCC discovery and single-revision POC
Confirm installed WCC version/patch, authentication, search pagination, date field/time zone, source/target rules and revision discovery with actual non-production responses. Create an immutable manifest keyed by environment and dID; include all eligible revisions, source rule, file size and expected renditions. Dry run is read-only. Confirm documented PUT migration request and GET verification against a single non-production revision; reconcile ambiguous outcomes before retry.

## Phase 3: Durable engine
Separate job and revision state machines; persistent leases and uniqueness across jobs, bounded worker pool, checkpoints, pause/resume, retry classification, exponential backoff and circuit breaker. No retry of uncertain writes without reconciliation. Do not hold DB transactions across WCC network calls. Verify target rule and rendition accessibility before SUCCESS. Record sanitized per-attempt errors and audit events. No direct WCC repository writes or physical file deletion.

## Phase 4: Dashboard and controls
Date-range preview, job history, drilldown, failed item search, safe retry, progress/throughput/ETA, exports. Distinguish unique content IDs, revisions, attempts, skipped records, failed records and verified logical bytes; not actual reclaimed filesystem space.

## Phase 5: Production readiness
SSO/RBAC, approved secrets management, TLS, network isolation, immutable audit, backup/recovery, load testing, incremental non-production and production pilots, reconciliation and operational sign-off. Benchmark Oracle-native migration tool. Confirm enterprise authorization before hosting any company-specific implementation in an external repository.
