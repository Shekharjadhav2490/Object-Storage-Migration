# WCC Object Storage Migration Manager

Java 21 / Spring Boot, Angular 20, Oracle JDBC utility for date-based WebCenter Content migration to OCI Object Storage. Intended for controlled pilot testing, not yet approved for production.

## Features
- Date-range draft, read-only content discovery and manifest review.
- Revision-level migration through Oracle WCC REST v1.1; preflight source/identity checks and target metadata verification.
- Durable job/revision/attempt/event records; bounded worker pool, pause/resume/cancel, pre-write retry, circuit pause, read-only reconciliation of uncertain writes.
- Dashboard refresh, job drill-down, statuses and errors, attempts, job events, paginated CSV export.
- Default isolated local simulation; WCC discovery and writes disabled unless separately configured.

## Run locally (Windows Git Bash)
Prerequisites: Java 21, Maven 3.9+, Node 22.12+ and npm. No Docker required.

Terminal 1 from the repository root:
```bash
cd backend
mvn clean test
mvn spring-boot:run
```

Terminal 2:
```bash
cd frontend
npm install
npm run build
npm start
```
Open http://localhost:4200. Health: http://localhost:8080/api/v1/health.

### Demo walkthrough
Create a draft (e.g. 2020-01-01 through 2020-01-03, source FS_DEMO, target OCI_DEMO). Select it, Discover / dry run, inspect entries, Start. There are three simulated revisions per date; the second revision per date generates one transient read failure, retried after 30 seconds. Use Pause / Resume, filter statuses, inspect attempts, and export current page. No WCC calls in demo. Simulated external rule state is in-memory and resets on application restart; utility job history persists. All demo outcomes are simulated.

The default H2 file is backend/data/migration-demo. When overriding the demo H2 JDBC URL, include `DB_CLOSE_ON_EXIT=FALSE` so Spring can release the ownership guard before H2 closes. Phase 1 used backend/data/migration; it is not automatically copied to avoid mixing demo data with older records.

## Oracle development/pilot schema
Ask a DBA for a dedicated utility schema and approved Oracle network/TLS configuration. Apply the numbered scripts in database/ from 001_schema.sql through 006_repository_metrics.sql once, in sequence, as the utility schema owner. If earlier scripts were applied, apply only the remaining numbered scripts. Never run them in the WCC schema.

For real read-only discovery, configure the variables in documentation/WCC_SETUP.md and start using the oracle profile. Use a separate schema per WCC environment; never share a demo and real schema. WCC mode requires HTTPS, an approved query template, allowlisted rules/buckets and local operator key. Real writes remain disabled unless MIG_LIVE_WRITE=true is explicitly set before startup. Keep the backend and frontend bound to loopback. This is not an enterprise SSO/RBAC implementation.

## Operational features
Excel export contains summary, revision details, daily and monthly verified totals, and attempt errors. The repository dashboard shows twelve daily, weekly (Monday start), or monthly buckets of first verified migrations, plus trailing-hour logical throughput and conditional ETA. The charts use the JVM time zone, which must stay consistent with the time zone used to write verification timestamps. Set `-Duser.timezone=UTC` for new installations. Optional SMTP sends job event notifications only in real WCC mode. Local Admin, Operator and Viewer keys enforce role permissions; only Admin can read mutation audit history. See WCC_SETUP for settings. This is not enterprise SSO.

## Additional rendition verification
Live pilot requires explicit MIG_EXPECTED_CORE_RENDITIONS (none, web, alternate, or web,alternate) for a homogeneous, independently checked manifest. All listed attachments are captured and compared before/after. Unknown optional core renditions, DAM conversions, thumbnails/previews and direct OCI integrity still require an independent inventory. Older successful rows are not retrospectively verified. See WCC_SETUP.

## API
- GET /api/v1/health, /dashboard, /settings, /jobs
- POST /api/v1/jobs (create DRAFT)
- POST /api/v1/jobs/{id}/discover (read-only)
- POST /api/v1/jobs/{id}/actions/{start|pause|resume|cancel|retry}
- GET /api/v1/jobs/{id}/summary, /items, /events
- GET /api/v1/jobs/{id}/items/{itemId}/attempts
- POST /api/v1/jobs/{id}/items/{itemId}/reconcile (read-only)
- GET /api/v1/jobs/{id}/report.csv?status=&offset=0&limit=1000 (paginated CSV)
- GET /api/v1/portfolio/history?period=DAILY (DAILY, WEEKLY, MONTHLY) and /api/v1/portfolio/throughput

## Windows hosting
See deployment/WINDOWS_SERVER.md. The worker capacity is configured at startup; Admin may adjust the dispatch limit within that capacity while running. Global API pacing defaults to 10 requests/sec. Runtime limit resets on restart.

## Safety and limitations
A configurable UTC daily write window (`MIG_WINDOW_START_UTC`, `MIG_WINDOW_END_UTC`) allows automatic dispatch only inside the window; in-flight requests settle. Primary checksum streams are capped at 100 MB per revision by default (`MIG_MAX_CHECKSUM_BYTES`); larger files fail before writes until an approved higher limit is configured. No downloaded files are persisted.
A pilot ceiling of 1,000 revisions per job by default (configurable to 10,000) and one worker by default (up to 64) are deliberate. This is a single-instance JDBC worker implementation, not the earlier proposed Spring Batch implementation. Do not run multiple instances against one schema; persistent ownership prevents accidental concurrent startup. A hard crash retains ownership until manual offline recovery. No WCC repository writes, physical file deletion or direct OCI uploads.

WCC search scope is original document creation date, then eligible released non-checked-out revisions with the selected source rule. Search results depend on the WCC index and service account. Unindexed/non-released records and revisions not represented by search results are not covered. Search query format, date semantics, pagination and historical revision coverage need validation against actual WCC.

SUCCESS in WCC mode means the target storage rule and expected primary object metadata (allowed bucket, online storage tier, primary size) were reported by WCC. New SUCCESS results also require a matching pre/post primary SHA-256 from streamed WCC revision downloads. Older successes have no baseline. This is not independent direct OCI retrieval or verification of every expected rendition. Do not treat logical bytes as reclaimed source space. Dashboard totals are job-revision entries and can include overlapping manifests. A timeout after a possible write is never automatically retried; it enters reconciliation. No raw remote response body or credentials are retained.

See [development status](documentation/DEVELOPMENT_STATUS.md), [WCC setup](documentation/WCC_SETUP.md), and the [production runbook](deployment/PRODUCTION_RUNBOOK.md) for verification and release gates.
Oracle documentation: https://docs.oracle.com/en/cloud/paas/webcenter-content/wc-objectstorage-integration/index.html
