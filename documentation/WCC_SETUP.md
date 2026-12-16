# Real WCC integration (non-production pilot only)

## Prerequisites
- WCC version/patch supports OCIObjectStorage and xStorageRule relocation. Confirm enabled component, configured OCI storage provider, source rules and destination rule.
- Approved service account can read required content and storage metadata; bucket/object details may require administrative privileges. Restrict the account as much as feasible.
- Approved TLS truststore; never disable verification.
- Dedicated utility Oracle schema for exactly one WCC instance/environment. Apply all five database scripts once.
- Confirm approved original-content-date UQF search query using WCC REST search with a known small date range. Use literal placeholders {from} and {toExclusive} (ISO calendar dates substituted by the adapter). No default guessed query is supplied. Confirm the selected result date field dDocCreatedDate and UTC semantics for the deployed patch. Validate search completeness and versions with known historical documents.
- Use allowed Standard/InfrequentAccess target buckets only. Archive retrieval and tier migration are outside this pilot.

## Configure Git Bash locally (never commit or paste secrets)
```bash
export SPRING_PROFILES_ACTIVE=oracle
export MIG_MODE=wcc
export MIG_LIVE_WRITE=false
export MIG_DB_URL='jdbc:oracle:thin:@//DB_HOST:1521/SERVICE'
export MIG_DB_USER='WCC_MIGRATION'
read -rsp 'DB password: ' MIG_DB_PASSWORD; echo; export MIG_DB_PASSWORD
export MIG_WCC_URL='https://WCC_HOST:16200/documents/wcc/api/v1.1'
export MIG_SOURCE_RULES='DispByContentId'
export MIG_TARGET_RULES='OCIObjectStorageRule'
export MIG_BUCKETS='APPROVED_BUCKET'
read -rp 'Approved UQF search template: ' MIG_SEARCH_TEMPLATE; export MIG_SEARCH_TEMPLATE
read -rsp 'WCC bearer token: ' MIG_WCC_TOKEN; echo; export MIG_WCC_TOKEN
read -rsp 'Local operator key (24+ random characters): ' MIG_OPERATOR_KEY; echo; export MIG_OPERATOR_KEY
export MIG_MAX_REVISIONS=10
export MIG_WORKERS=1
export MIG_RETRY_SECONDS=30
# Optional UTC window; omit both for continuous operation.
export MIG_WINDOW_START_UTC='22:00'
export MIG_WINDOW_END_UTC='05:00'
export MIG_MAX_CHECKSUM_BYTES=100000000
cd backend
mvn spring-boot:run
```

Alternatively unset MIG_WCC_TOKEN and supply MIG_WCC_USER and MIG_WCC_PASSWORD through an approved local secrets mechanism. The adapter accepts either static bearer or Basic; bearer refresh is not automated. Rotate expired credentials by controlled restart. The key is entered into the dashboard connection form, retained only in browser memory and sent in a custom header to the local backend. This is local pilot access control, not per-user audit/SSO. Do not expose it publicly.

## Read-only acceptance gate
1. Create a tiny date-range draft and discover. Check every content ID, dID, revision, source rule, date and logical size against the native WCC UI or an independently approved read-only inventory.
2. Confirm old revisions are not silently excluded by WCC search/index. Compare the expected counts and ensure the query selects original creation dates; verify time-zone/date boundaries. Check in-flight/locked/unreleased/archived content exclusions.
3. Use a non-production backup and test restore. Verify destination bucket and access for the service account.
4. Only after operator approval stop the backend, set MIG_LIVE_WRITE=true and restart. Use one worker and at most ten revisions, initially only one test revision if possible. Start the approved manifest from the dashboard.
5. After each result, validate WCC storage rule, native, web and alternate renditions if expected, attachments/previews if applicable, actual download/retrieval and independent checksum. Verify source reclamation only by Oracle-supported process. Do not delete source files manually.

## Recovery and retries
Pause prevents new dispatches while active requests settle. Restart after graceful shutdown pauses RUNNING jobs and marks unfinished attempts/revisions as uncertain. If a process crashes, MIG_RUNTIME.OWNER_ID remains set intentionally. Only after the prior process is confirmed stopped, no second instance exists, and in-flight WCC operations have been investigated, a DBA may clear the stale guard:
```sql
UPDATE MIG_RUNTIME SET OWNER_ID=NULL WHERE ID=1 AND OWNER_ID='<confirmed stale owner UUID>';
COMMIT;
```
Do not clear it while a process is active. Restart in the same mode; interrupted items become RECONCILE_REQUIRED. Reconcile is GET-only. If target metadata is verified, the item can become SUCCESS; if source is still reported or verification is inconclusive, leave unresolved and investigate with the WCC administrator. Never automatically reissue uncertain writes. Overlapping jobs with unresolved revisions are blocked from starting. Definite pre-write FAILED items may be prepared for retry and explicitly resumed. Cancellation never undoes successful migrations.

Automatic retries are limited to transient read/preflight errors (up to three total attempts before operator action). A transient failure streak pauses dispatch. Record diagnostics include HTTP status, safe internal code and stage-level details; raw WCC response bodies are intentionally not logged. Consult restricted WCC server logs for complete Oracle diagnostics.

## Primary integrity and window
Before each new write, the adapter streams the primary revision from WCC, validates the size and persists SHA-256. After the storage change it compares a new stream with the saved baseline. A reconciliation without a baseline cannot become SUCCESS. No data is written to local disk. This adds approximately twice the primary logical volume in WCC-to-utility network traffic; benchmark the impact before scaling. The configured window is UTC and supports overnight ranges. New dispatch and writes are deferred outside it; an already-issued call may finish later. No schedule is configured by default. Earlier success rows are not retrospectively checksum-verified.

## Local role-based access and SMTP
MIG_OPERATOR_KEY is required in WCC mode; optionally configure distinct random keys (24+ characters) via MIG_ADMIN_KEY and MIG_VIEWER_KEY. Set MIG_ADMIN_NAME, MIG_OPERATOR_NAME and MIG_VIEWER_NAME to approved actor labels. Admin and Operator can mutate jobs; Viewer can read reports but not mutate; Admin alone can read the mutation audit. Shared role keys are not per-person identity, and the audit is not tamper-proof. Keep all keys outside Git. Demo mode has unrestricted local access.

Optional notifications (disabled by default, never sent in demo):
```bash
export MIG_NOTIFICATIONS_ENABLED=true
export MIG_MAIL_FROM='approved-sender@example.invalid'
export MIG_MAIL_TO='approved-recipient@example.invalid'
export SPRING_MAIL_HOST='approved-smtp.example.invalid'
export SPRING_MAIL_PORT=587
export SPRING_MAIL_USERNAME='approved-user'
read -rsp 'SMTP password: ' SPRING_MAIL_PASSWORD; echo; export SPRING_MAIL_PASSWORD
export SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH=true
export SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE=true
export SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_REQUIRED=true
```
Replace the placeholders with approved internal configuration. Use the documented Spring Boot mail properties in a private external configuration file if environment map binding differs. Configure TLS identity checking and bounded timeouts (included defaults). Notification records are queued atomically with job events; messages contain only job reference and event category. SMTP outcomes may be uncertain; UNKNOWN and SENDING are not automatically resent. Review against mail relay logs before any manually approved resend.

## Additional rendition pilot validation
Set MIG_EXPECTED_CORE_RENDITIONS to web, alternate, web,alternate or none before live pilot startup. This is an explicit assertion of expected core renditions for each selected revision; only use a homogeneous independently verified manifest. Do not use none unless the source inventory supports it. The utility downloads each configured core rendition and every attachment returned by the revision attachment-list API, saves an immutable baseline (including an empty inventory), compares the post-write inventory and SHA-256 values, and checks target core metadata for required web/alternate entries. A new SUCCESS requires matching primary and additional baseline. Reconciliation of old uncertain entries without the additional baseline fails closed. The additional rendition group has a separate total byte limit equal to MIG_MAX_CHECKSUM_BYTES; large groups or more than 100 attachments are blocked before writes. Attachment inventory completeness and core presence must be tested against deployed WCC. Thumbnails, previews, DAM conversions and independent OCI reads are outside this implementation.

## Production blockers
Actual WCC payloads, complete repository discovery, non-primary rendition integrity and independent direct OCI checksums, token refresh, enterprise SSO and immutable per-user audit, approved notification channel testing, full-volume performance, rollback procedure, secure deployment and multi-instance scaling are unverified or not implemented. Do not run the 50 TB production migration until these gates are met. Compare against Oracle's native migration tool before committing to the API approach.
