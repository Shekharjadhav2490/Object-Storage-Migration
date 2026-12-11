# Object Storage Migration Manager

Phase 1 foundation for a controlled Oracle WebCenter Content (WCC) file-system to OCI Object Storage migration.

## Implemented
- Java 21 / Spring Boot REST API with persistent migration job drafts and dashboard counts.
- Angular dashboard, date-range job creation and recent job history.
- Oracle schema and Oracle JDBC profile; H2 file database for local-only development.
- Input validation, repeatable integration tests and a local-only server binding.

## Safety boundary
This phase **does not call WCC or migrate documents**. A created job is DRAFT and its selected dates are not yet used to discover documents. Live execution, WCC discovery, revision validation, retries, worker leases, authorization and audit controls are required before production use. Never expose this unauthenticated development server to a network. No credentials, real content IDs or customer endpoints belong in Git.

## Local quick start (Windows Git Bash)
Prerequisites: JDK 21, Maven 3.9+, Node.js 22.12+ (Node 22 LTS recommended), npm.

Terminal 1:
```bash
cd backend
mvn clean test
mvn spring-boot:run
```

Terminal 2 (from repo root):
```bash
cd frontend
npm install
npm start
```
Open http://localhost:4200. Backend: http://localhost:8080/api/v1/health.
The default H2 database persists under backend/data (ignored by Git). The frontend dev proxy forwards /api requests.

## Oracle database (development only)
Have a DBA provision a dedicated utility schema, separate from WCC. Run database/001_schema.sql once as that schema owner. The script is also the local H2 initialization script; Oracle SQL initialization is disabled to prevent accidental schema changes.

```bash
export SPRING_PROFILES_ACTIVE=oracle
export MIG_DB_URL='jdbc:oracle:thin:@//localhost:1521/FREEPDB1'
export MIG_DB_USER='WCC_MIGRATION'
read -rsp 'Database password: ' MIG_DB_PASSWORD; echo
export MIG_DB_PASSWORD
cd backend
mvn spring-boot:run
```
Use an approved TLS/wallet configuration where required. Keep credentials local.

## API
- GET /api/v1/health
- GET /api/v1/dashboard
- GET /api/v1/jobs (100 latest)
- POST /api/v1/jobs (creates a DRAFT; never executes WCC)

Oracle integration documentation: https://docs.oracle.com/en/cloud/paas/webcenter-content/wc-objectstorage-integration/index.html

See documentation/ROADMAP.md for acceptance criteria and next stages.
