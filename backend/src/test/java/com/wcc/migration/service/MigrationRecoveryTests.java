package com.wcc.migration.service;

import com.wcc.migration.wcc.MigrationSettings;
import com.wcc.migration.wcc.WccFailure;
import com.wcc.migration.wcc.WccGateway;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class MigrationRecoveryTests {
    @TempDir java.nio.file.Path directory;
    private java.sql.Connection databaseAnchor;
    @org.junit.jupiter.api.AfterEach void closeDatabaseAnchor() throws java.sql.SQLException {
        if(databaseAnchor!=null) databaseAnchor.close();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 8, 16, 32, 64})
    void engineReachesConfiguredConcurrency(int workers) throws Exception {
        try (var source = new com.zaxxer.hikari.HikariDataSource()) {
            source.setJdbcUrl("jdbc:h2:mem:workers-" + workers + ";MODE=Oracle");
            source.setUsername("sa");
            new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(source);
            var db = new JdbcTemplate(source);
            var arrivals = new CountDownLatch(workers);
            var release = new CountDownLatch(1);
            FaultGateway gateway = new FaultGateway() {
                @Override public int migrate(Revision revision, String target) {
                    arrivals.countDown();
                    try {
                        if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Worker barrier timed out");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    return super.migrate(revision, target);
                }
            };
            var settings = new MigrationSettings(new MockEnvironment().withProperty("mig.workers", Integer.toString(workers)));
            var engine = new MigrationEngine(db, new TransactionTemplate(new DataSourceTransactionManager(source)), gateway, settings);
            engine.acquire();
            try {
                seedJob(db, "parallel", java.util.stream.LongStream.range(10, 10 + workers).toArray());
                engine.action("parallel", "start");
                engine.tick();
                assertTrue(arrivals.await(15, TimeUnit.SECONDS), "All workers should arrive before any write finishes");
                assertEquals(workers, engine.workerMetrics().get("active"));
                release.countDown();
                drive(engine, () -> "COMPLETED".equals(jobState(db, "parallel")));
                assertEquals(workers, gateway.writes.size());
                assertTrue(gateway.writes.values().stream().allMatch(n -> n == 1));
            } finally {
                release.countDown();
                engine.stop();
            }
        }
    }

    @Test void preWriteRetryAndPostWriteUncertaintyNeverReplayTheWrite() throws Exception {
        var db = database();
        var gateway = new FaultGateway();
        var engine = engine(db, gateway);
        engine.acquire();
        try {
            seedJob(db, "faults", 1, 2, 8, 3, 4);
            engine.action("faults", "start");
            try {
                drive(engine, () -> "COMPLETED_WITH_ERRORS".equals(jobState(db, "faults")));
            } catch (AssertionError failure) {
                throw new AssertionError("Job="+jobState(db,"faults")+"; revisions="+db.queryForList("SELECT DID,STATUS FROM MIG_CONTENT WHERE JOB_ID='faults' ORDER BY DID")+"; workers="+engine.workerMetrics()+"; attempts="+db.queryForList("SELECT C.DID,A.ATTEMPT_NO,A.ERROR_CODE FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON C.ID=A.MIG_CONTENT_ID WHERE C.JOB_ID='faults' ORDER BY C.DID,A.ATTEMPT_NO"),failure);
            }
            assertEquals("SUCCESS", state(db, "faults", 1));
            assertEquals("RECONCILE_REQUIRED", state(db, "faults", 2));
            assertEquals("RECONCILE_REQUIRED", state(db, "faults", 3));
            assertEquals("VALIDATION_FAILED", state(db, "faults", 4));
            assertEquals(2, db.queryForObject("""
                SELECT COUNT(*) FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON C.ID=A.MIG_CONTENT_ID
                WHERE C.JOB_ID='faults' AND C.DID=1
                """, Integer.class));

            reconcile(engine, db, 2);
            reconcile(engine, db, 3);
            reconcile(engine, db, 4);
            assertEquals("SUCCESS", state(db, "faults", 2));
            assertEquals("RECONCILE_REQUIRED", state(db, "faults", 3));
            assertEquals("VALIDATION_FAILED", state(db, "faults", 4));
            assertEquals(Map.of(1L,1, 2L,1, 3L,1, 4L,1, 8L,1), gateway.writes);

            seedJob(db, "overlap", 1, 3);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> engine.action("overlap", "start"));
            seedJob(db, "already-verified", 1);
            engine.action("already-verified", "start");
            drive(engine, () -> "COMPLETED".equals(jobState(db, "already-verified")));
            assertEquals("SKIPPED", state(db, "already-verified", 1));
            assertEquals(1, gateway.writes.get(1L));
        } finally {
            engine.stop();
        }
        assertNull(db.queryForObject("SELECT OWNER_ID FROM MIG_RUNTIME WHERE ID=1", String.class));
    }

    @Test void restartRecoversPersistedClaimsAfterOfflineGuardRelease() throws Exception {
        var db = database();
        seedJob(db, "interrupted", 5, 6, 7);
        db.update("UPDATE MIG_JOB SET STATUS='RUNNING' WHERE ID='interrupted'");
        db.update("INSERT INTO MIG_RUNTIME (ID,RUN_MODE,OWNER_ID) VALUES (1,'demo','prior-process')");
        db.update("UPDATE MIG_CONTENT SET STATUS='IN_PROGRESS' WHERE DID=5");
        db.update("UPDATE MIG_CONTENT SET STATUS='VERIFYING' WHERE DID=6");
        db.update("""
            INSERT INTO MIG_ATTEMPT (MIG_CONTENT_ID,ATTEMPT_NO,STARTED_AT)
            SELECT ID,1,CURRENT_TIMESTAMP FROM MIG_CONTENT WHERE DID IN (5,6)
            """);
        var gateway = new FaultGateway();
        var restart = engine(db, gateway);
        try {
            assertThrows(IllegalStateException.class, restart::acquire);
            assertEquals("IN_PROGRESS", state(db, "interrupted", 5));
            // Simulate the operator confirming the crashed process is gone.
            db.update("UPDATE MIG_RUNTIME SET OWNER_ID=NULL WHERE OWNER_ID='prior-process'");
            restart.acquire();
            assertEquals("PAUSED", jobState(db, "interrupted"));
            assertEquals("RECONCILE_REQUIRED", state(db, "interrupted", 5));
            assertEquals("RECONCILE_REQUIRED", state(db, "interrupted", 6));
            assertEquals("PENDING", state(db, "interrupted", 7));
            assertEquals(2, db.queryForObject("""
                SELECT COUNT(*) FROM MIG_ATTEMPT WHERE ERROR_CODE='INTERRUPTED' AND ENDED_AT IS NOT NULL
                """, Integer.class));
            assertTrue(gateway.writes.isEmpty());
            restart.action("interrupted", "resume");
            drive(restart, () -> "COMPLETED_WITH_ERRORS".equals(jobState(db, "interrupted")));
            assertEquals(Map.of(7L,1), gateway.writes);
        } finally {
            restart.stop();
        }
    }

    private JdbcTemplate database() throws java.sql.SQLException {
        var source = new DriverManagerDataSource("jdbc:h2:file:" + directory.resolve("migration") + ";MODE=Oracle", "sa", "");
        // Keep the file database open across short-lived JDBC operations on Windows.
        databaseAnchor=source.getConnection();
        new ResourceDatabasePopulator(new ClassPathResource("schema-h2.sql")).execute(source);
        return new JdbcTemplate(source);
    }

    private MigrationEngine engine(JdbcTemplate db, FaultGateway gateway) {
        var settings = new MigrationSettings(new MockEnvironment().withProperty("mig.retry-seconds", "1"));
        return new MigrationEngine(db, new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource())),
            gateway, settings);
    }

    private void seedJob(JdbcTemplate db, String job, long... revisions) {
        db.update("""
            INSERT INTO MIG_JOB(ID,NAME,FROM_DATE,TO_DATE,SOURCE_RULE,TARGET_RULE,STATUS,CREATED_AT)
            VALUES (?, ?,CURRENT_DATE,CURRENT_DATE,'FS','OCI','READY',CURRENT_TIMESTAMP)
            """,job,job);
        for (long did : revisions) {
            db.update("""
                INSERT INTO MIG_CONTENT(JOB_ID,CONTENT_ID,DID,REVISION_LABEL,CONTENT_DATE,SOURCE_RULE,
                    TARGET_RULE,FILE_SIZE_BYTES,STATUS)
                VALUES (?,'test',?,'1',CURRENT_TIMESTAMP,'FS','OCI',10,'PENDING')
                """,job,did);
        }
    }

    private void reconcile(MigrationEngine engine, JdbcTemplate db, long did) throws Exception {
        long row = db.queryForObject("SELECT ID FROM MIG_CONTENT WHERE JOB_ID='faults' AND DID=?", Long.class, did);
        engine.reconcile("faults", row);
        drive(engine, () -> engine.workerMetrics().get("active").equals(0));
    }

    private String jobState(JdbcTemplate db, String job) {
        return db.queryForObject("SELECT STATUS FROM MIG_JOB WHERE ID=?", String.class, job);
    }

    private String state(JdbcTemplate db, String job, long did) {
        return db.queryForObject("SELECT STATUS FROM MIG_CONTENT WHERE JOB_ID=? AND DID=?", String.class, job, did);
    }

    private void drive(MigrationEngine engine, BooleanSupplier complete) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        while (!complete.getAsBoolean() && System.nanoTime() < deadline) {
            engine.tick();
            Thread.sleep(25);
        }
        assertTrue(complete.getAsBoolean(), "Migration did not settle before timeout");
    }

    private static class FaultGateway implements WccGateway {
        private final Map<Long,Integer> writes = new ConcurrentHashMap<>();
        private final java.util.Set<Long> moved = ConcurrentHashMap.newKeySet();
        private boolean preWriteTimeout;

        @Override public boolean demo() { return true; }
        @Override public void discover(LocalDate from, LocalDate to, String rule, Consumer<Revision> consumer) {
            throw new UnsupportedOperationException();
        }
        @Override public Inspection inspect(Revision r, String target) {
            if (r.did()==1 && !preWriteTimeout) {
                preWriteTimeout=true;
                throw timeout();
            }
            return new Inspection(r.did(), r.contentId(), moved.contains(r.did()) ? target : r.rule(), moved.contains(r.did()));
        }
        @Override public Digest primaryDigest(Revision r, long maxBytes) {
            String hash = r.did()==4 && moved.contains(r.did()) ? "b".repeat(64) : "a".repeat(64);
            return new Digest(hash,r.bytes());
        }
        @Override public Map<String,Digest> additionalDigests(Revision r, long maxBytes) { return Map.of(); }
        @Override public int migrate(Revision r, String target) {
            writes.merge(r.did(),1,Integer::sum);
            if (r.did()!=3) moved.add(r.did());
            if (r.did()==2 || r.did()==3) throw timeout();
            return 204;
        }
        private WccFailure timeout() {
            return new WccFailure(null,"API_TIMEOUT","Injected API timeout",true);
        }
    }
}
