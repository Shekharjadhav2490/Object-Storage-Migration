# Native Windows Server pilot

Use Java 21 and a dedicated Windows service identity. No Docker is required.
Build backend with mvn clean verify and frontend with npm install / npm run build.
Deploy the backend jar and Angular static build through an approved internal web server/reverse proxy. Keep backend on 127.0.0.1. Do not expose the development Angular server or shared role keys to an untrusted network.

## Concurrency
MIG_WORKERS defaults to 1, maximum 64. MIG_REQUESTS_PER_SECOND defaults to 10, maximum 100, shared across all WCC HTTP calls in this instance. Both require restart. Begin at one worker; benchmark 4, 8, 16 and higher only with WCC owner approval. One active migration job and one process per schema remain mandatory. Existing circuit pause and persistent recovery remain enabled. Rate pacing limits request starts, not bandwidth or in-flight calls.

## Windows service
Obtain an approved WinSW binary from your organization, verify its signature/hash, and rename it WccMigration.exe beside WccMigration.xml. Adapt the supplied XML example to installed paths. Configure credentials through an approved service-account secret mechanism, not the XML or repository. Set working directory and grant the service account only necessary access. From elevated PowerShell, preview and then run `./Install-WccMigration.ps1 -InstallDirectory <directory>`. Configure the dedicated service identity and confirm that the local database directory is writable before starting the service manually. Verify the loopback health endpoint and logs. Use WccMigration.exe stop before upgrades; pause migration and wait for active requests first. Choose automatic startup in Windows Services after the smoke test and restart validation pass. Never clear the database ownership guard while an old process is running.

Live writes remain disabled by default. Validate Oracle DDL, WCC, TLS, SSO, reverse proxy, SMTP, recovery and actual throughput before production.

Use Install-WccMigration.ps1 and Remove-WccMigration.ps1 with -InstallDirectory and -WhatIf to preview. Installation does not start the service. Worker statistics are process-local task counts (including discovery/reconciliation), not verified revision counts. Two consecutive transient outcomes halve dispatch capacity; administrators restore it manually after investigation. Existing circuit pause remains.

The Windows Server 2022 CI job parses both scripts, exercises install and removal with `-WhatIf` in a path containing spaces, and boots the packaged demo JAR against H2. On the target host, use the approved WinSW binary to verify install, start, pause and drain, stop, restart, and uninstall under the dedicated service identity. Confirm local log permissions and persistence of the database after uninstall.
