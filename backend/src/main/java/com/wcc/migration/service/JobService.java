package com.wcc.migration.service;

import com.wcc.migration.api.MigrationController.CreateJob;
import com.wcc.migration.api.MigrationController.Job;
import com.wcc.migration.api.MigrationController.Dashboard;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JobService {
    private final JdbcTemplate db;
    private final com.wcc.migration.wcc.MigrationSettings settings;
    public JobService(JdbcTemplate db, com.wcc.migration.wcc.MigrationSettings settings) { this.db = db; this.settings=settings; }

    public void checkDatabase() { db.queryForObject("SELECT 1 FROM DUAL", Integer.class); }

    @Transactional
    public Job create(CreateJob r) {
        var job = new Job(UUID.randomUUID().toString(), r.name().strip(), r.fromDate(), r.toDate(),
            r.sourceRule().strip(), r.targetRule().strip(), "DRAFT", LocalDateTime.now(ZoneOffset.UTC));
        db.update("INSERT INTO MIG_JOB (ID, NAME, FROM_DATE, TO_DATE, SOURCE_RULE, TARGET_RULE, STATUS, CREATED_AT) VALUES (?,?,?,?,?,?,?,?)",
            job.id(),job.name(),Date.valueOf(job.fromDate()),Date.valueOf(job.toDate()),
            job.sourceRule(),job.targetRule(),job.status(),Timestamp.valueOf(job.createdAt()));
        return job;
    }

    public List<Job> list() {
        return db.query("SELECT ID, NAME, FROM_DATE, TO_DATE, SOURCE_RULE, TARGET_RULE, STATUS, CREATED_AT FROM MIG_JOB ORDER BY CREATED_AT DESC, ID FETCH FIRST 100 ROWS ONLY",
            (rs,n) -> new Job(rs.getString("ID"),rs.getString("NAME"),rs.getDate("FROM_DATE").toLocalDate(),
                rs.getDate("TO_DATE").toLocalDate(),rs.getString("SOURCE_RULE"),rs.getString("TARGET_RULE"),
                rs.getString("STATUS"),rs.getTimestamp("CREATED_AT").toLocalDateTime()));
    }

    public Dashboard dashboard() {
        long[] jobCounts = db.queryForObject("SELECT COUNT(*) TOTAL, COALESCE(SUM(CASE WHEN STATUS='DRAFT' THEN 1 ELSE 0 END),0) DRAFTS FROM MIG_JOB",
            (rs,n) -> new long[]{rs.getLong("TOTAL"),rs.getLong("DRAFTS")});
        return db.queryForObject("""
            SELECT COUNT(*) TOTAL,
            COALESCE(SUM(CASE WHEN STATUS='SUCCESS' THEN 1 ELSE 0 END),0) MIGRATED,
            COALESCE(SUM(CASE WHEN STATUS IN ('FAILED','VALIDATION_FAILED') THEN 1 ELSE 0 END),0) FAILED,
            COALESCE(SUM(CASE WHEN STATUS IN ('PENDING','RETRY_PENDING') THEN 1 ELSE 0 END),0) PENDING,
            COALESCE(SUM(CASE WHEN STATUS IN ('IN_PROGRESS','VERIFYING') THEN 1 ELSE 0 END),0) ACTIVE_COUNT,
            COALESCE(SUM(CASE WHEN STATUS='SUCCESS' THEN COALESCE(FILE_SIZE_BYTES,0) ELSE 0 END),0) VERIFIED_BYTES
            FROM MIG_CONTENT
            """, (rs,n) -> {
                long total=rs.getLong("TOTAL"), migrated=rs.getLong("MIGRATED"), failed=rs.getLong("FAILED"),
                    pending=rs.getLong("PENDING"), active=rs.getLong("ACTIVE_COUNT");
                return new Dashboard(jobCounts[0],jobCounts[1],total,migrated,failed,pending,active,
                    total-migrated-failed-pending-active,rs.getLong("VERIFIED_BYTES"),settings.live());
            });
    }
}
