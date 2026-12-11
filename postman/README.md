# Local API smoke test

Run the backend first. Example:

```bash
curl -fsS http://localhost:8080/api/v1/health
curl -fsS http://localhost:8080/api/v1/dashboard
curl -fsS -X POST http://localhost:8080/api/v1/jobs -H 'Content-Type: application/json' -d '{"name":"Pilot draft","fromDate":"2020-01-01","toDate":"2020-12-31","sourceRule":"FS_EXAMPLE","targetRule":"OCI_EXAMPLE"}'
curl -fsS http://localhost:8080/api/v1/jobs
```

These are illustrative rule names. No WCC call is performed.
