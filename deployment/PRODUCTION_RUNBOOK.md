# WCC storage migration — release and operations runbook

Status: proposed runbook, not production approval. Do not enable live writes until the organization approves the pilot.

## 1. Prerequisites and owners
- WCC administrator: confirm version and bundle patch; OCIObjectStorage component, source/target rules, destination buckets, allowed tier, WCC REST capabilities, access and authoritative revision inventory.
- Database administrator: provision dedicated Oracle utility schema and backups. Apply 001–006 in order; verify constraints and indexes. Never execute on WCC repository schema.
- Security/network owner: approve service account, TLS trust, internal endpoint, approved SMTP relay, access controls, logging and repository privacy. Replace local role keys with enterprise SSO before shared deployment.
- Storage owner: verify bucket lifecycle policy, no archive transition during pilot, quota and access, backup/restore and vendor-supported rollback.
- Migration owner: approve manifests, windows, limits and stop thresholds; compare with Oracle native migration tool.

## 2. Release gates
1. GitHub CI backend and frontend must pass. Run local demo, inspect expected counts, retries, pause/resume, report workbook and checksums. No email sent in demo.
2. Apply scripts to disposable Oracle schema, verify DB connectivity and application restart. Test interrupted request recovery; never clear a live owner.
3. Start real WCC discovery with live writes disabled. Validate original creation date semantics and historical revision scope against a separate authoritative inventory. Document exclusions and compare per-revision size, expected core renditions and attachments.
4. Create a tiny homogeneous non-production manifest; verify expected core policy and independent backup. Approve one revision and one worker. Confirm retrieval and checksums before/after, including previews/thumbnails/DAM as applicable. Independently inspect destination OCI objects and source location behavior.
5. Test missing source, permission failures, timeout after write, checksum mismatch, closed window, restart, overlapping manifests and stale guard recovery. Confirm no unsafe automatic write retries. Verify test SMTP with approved mailbox and no customer metadata.
6. Benchmark 10, 100, 1,000 revisions, then approved size-based pilot. Measure WCC API latency, errors, storage/provider throughput, JVM, DB, network, native retrieval and business response times. Compare baseline. Set written stop thresholds with service owner; no universal threshold asserted.
7. Obtain signed production approval for deployment topology, SSO, role audit, backup/recovery, supported reverse migration, workload cap, operational staffing and reconciliation plan.

## 3. Daily operating sequence
- Confirm service health, time window, storage rules, bucket, capacity, approved manifest and no unresolved overlapping revisions.
- Discover read-only, review count/bytes and excluded items; save approved manifest/report.
- Start bounded migration. Monitor errors, verified entries, pending/active queue, WCC health and rolling throughput.
- Pause immediately if service owner thresholds are breached or integrity differs. In-flight calls can settle; do not kill blindly.
- At window close no new writes should start. Review unresolved entries, job event and attempt history. Reconcile uncertain outcomes with GET only; investigate remote logs.
- Export job workbook and reconcile against source inventory. Retain in approved secure storage; protect content IDs/checksums.
- Repeat with approved date ranges. Report verified logical bytes separately from physical storage reclaimed, which must be independently measured.

### Repository metrics

The charts count the first recorded successful verification for each WCC revision ID across all jobs in the utility schema. The last bar is the current partial period. Rule-pair progress uses its existing latest-entry calculation, and per-job metrics use the selected job. Historical successes follow the verification policy in effect when they were recorded.

Repository throughput divides first-verified primary bytes in the last hour by 3,600 seconds. ETA divides the remaining known primary bytes by the bytes verified in that hour. The queue chooses the most recent non-cancelled entry per revision and counts work in ready, running and paused jobs. Pauses, closed windows, unknown sizes, future discovery and unresolved outcomes can extend the real schedule. A zero queue gives zero hours, and a nonempty queue without sufficient byte data yields an unavailable estimate.

### Oracle plan and connection pool review

- Apply 006 before benchmarking. Its status/revision/verification index supports first-verification ranking, and its revision/ID index supports overlap checks and revision ordering. Keep the existing job/queue, job/verification and attempt indexes until representative plans are available.
- Have the DBA gather optimizer statistics in the utility schema after a representative simulated load. Use `DBMS_XPLAN.DISPLAY_CURSOR` with actual row statistics on the history and throughput queries, worker claim, overlap check and item list. Record rows, buffer gets, elapsed time and sort/temp spill. Full scans may be appropriate for repository-wide aggregation. Compare plans with a sparse queue and with 100,000 historical records, along with concurrent polling.
- Spring Boot uses HikariCP. Start with the default maximum of ten connections per instance and validate using `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`, `SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT` and `SPRING_DATASOURCE_HIKARI_MAX_LIFETIME` against the approved schema session budget and idle network limits. Review active, idle, and pending connections and acquisition timeouts while running the worker matrix. Worker count and pool size serve different purposes. Gateway I/O takes place outside the claim transaction.
- Keep application logs restricted to the service owner and operators. Audit entries carry role, action path and status. Restrict job reports and review event/attempt detail before sharing externally. For shutdown, pause dispatch, wait for active work to drain, then stop the service. Investigate any retained runtime guard before a restart.

## 4. Recovery
Pause dispatch and retain evidence. Review source/target rule, WCC logs and actual rendition accessibility. Restore or reverse migrate only through a tested Oracle-supported procedure under change approval. Do not delete vault/weblayout files manually. A migration job cancellation is not a rollback. For a stale MIG_RUNTIME owner, follow the offline guard procedure in WCC_SETUP only after confirming the former process is stopped.

## 5. Final reconciliation and sign-off
Account for all original and newly eligible revisions, all rendition types, skipped/failed/cancelled/uncertain items and any index visibility gaps. Verify native and alternate/web retrieval, attachments, external previews, direct OCI object checks, business application access, backup recovery and source capacity reclaim. Obtain WCC, storage, database, business and security sign-offs before decommissioning any filesystem capacity.
