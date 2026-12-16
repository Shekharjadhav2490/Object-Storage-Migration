# Development status

The feature branch adds repository-wide daily, weekly and monthly verified migration charts, trailing-hour throughput, and an ETA for discovered work. The charts count the first recorded verification for each revision ID across all jobs. The rule-pair view and job metrics remain available.

## Verification

| Check | Result |
| --- | --- |
| Incoming GitHub Actions on `8f68d72` | Latest two branch runs passed |
| Java 21 backend `mvn clean verify` | 21 passed, zero failures, errors or skips |
| Simulated gateway, 1/4/8/16/32/64 workers | 100,000 revisions per setting, all passed |
| Engine dispatch, 1/4/8/16/32/64 workers | All configured workers reached the write barrier together, one simulated write per revision |
| Repository metrics against H2 | 100,000 revisions plus duplicate, skipped and unresolved rows, all three chart periods and ETA passed |
| Failure and recovery regression | Pre-write retry, delivered and undelivered write timeouts, checksum mismatch, duplicate handling, and guarded restart all passed |
| Frontend `npm run build` | Passed on Angular 20.3.36 |
| Headless Chromium demo | Draft, discovery, retry, migration, checksum, Excel export, chart periods, throughput and 390 px layout passed |
| Frontend production dependency audit | Zero advisories after the Angular patch update |
| Windows Server 2022 CI | Parses both scripts, exercises install and removal previews, and boots the demo JAR in a staging path containing spaces |

## Environment-dependent gates

- **Windows Server** needs service lifecycle testing with the approved WinSW binary, target service identity, file permissions and actual Service Control Manager. The CI smoke test launches the JAR directly and previews service commands.
- **Oracle** needs DDL application, representative execution plans and connection pool measurements in a disposable utility schema. H2 validates application behavior and query results against synthetic data.
- **WCC and OCI** need an independently reconciled nonproduction pilot for query/revision coverage, rendition retrieval, storage metadata, timeouts and recovery, and sustained throughput. Review enterprise authentication, TLS, restricted logging, notification delivery and change approval before shared deployment.

Development tests used simulated writes and local H2. Keep live migration disabled while the environment-dependent gates are open. See the [production runbook](../deployment/PRODUCTION_RUNBOOK.md).
