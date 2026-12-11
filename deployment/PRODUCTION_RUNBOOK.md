# WCC storage migration — release and operations runbook

Status: proposed runbook, not production approval. Do not enable live writes until the organization approves the pilot.

## 1. Prerequisites and owners
- WCC administrator: confirm version and bundle patch; OCIObjectStorage component, source/target rules, destination buckets, allowed tier, WCC REST capabilities, access and authoritative revision inventory.
- Database administrator: provision dedicated Oracle utility schema and backups. Apply 001–005 in order; verify constraints and indexes. Never execute on WCC repository schema.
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

## 4. Recovery
Pause dispatch and retain evidence. Review source/target rule, WCC logs and actual rendition accessibility. Restore or reverse migrate only through a tested Oracle-supported procedure under change approval. Do not delete vault/weblayout files manually. A migration job cancellation is not a rollback. For a stale MIG_RUNTIME owner, follow the offline guard procedure in WCC_SETUP only after confirming the former process is stopped.

## 5. Final reconciliation and sign-off
Account for all original and newly eligible revisions, all rendition types, skipped/failed/cancelled/uncertain items and any index visibility gaps. Verify native and alternate/web retrieval, attachments, external previews, direct OCI object checks, business application access, backup recovery and source capacity reclaim. Obtain WCC, storage, database, business and security sign-offs before decommissioning any filesystem capacity.
