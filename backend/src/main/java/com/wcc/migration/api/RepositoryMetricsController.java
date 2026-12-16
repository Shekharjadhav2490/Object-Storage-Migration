package com.wcc.migration.api;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/portfolio")
public class RepositoryMetricsController {
    // Use the same wall-clock convention as the existing JDBC TIMESTAMP writes.
    private static final ZoneId DATABASE_ZONE = ZoneId.systemDefault();
    private static final String FIRST_VERIFIED = """
        SELECT VERIFIED_AT, FILE_SIZE_BYTES,
               ROW_NUMBER() OVER (PARTITION BY DID ORDER BY VERIFIED_AT, ID) AS RN
        FROM MIG_CONTENT WHERE STATUS='SUCCESS' AND VERIFIED_AT IS NOT NULL
        """;
    private final JdbcTemplate db;

    public RepositoryMetricsController(JdbcTemplate db) {
        this.db = db;
    }

    public enum Period {
        DAILY, WEEKLY, MONTHLY;

        LocalDate start(LocalDate day) {
            return switch (this) {
                case DAILY -> day;
                case WEEKLY -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                case MONTHLY -> day.withDayOfMonth(1);
            };
        }

        LocalDate shift(LocalDate start, int periods) {
            return switch (this) {
                case DAILY -> start.plusDays(periods);
                case WEEKLY -> start.plusWeeks(periods);
                case MONTHLY -> start.plusMonths(periods);
            };
        }
    }

    public record Bucket(LocalDate start, long verifiedRevisions, long verifiedPrimaryBytes) {}
    public record History(String timeZone, List<Bucket> buckets) {}
    public record Throughput(long verifiedLastHour, long bytesLastHour, long remainingRevisions,
                             long remainingBytes, double revisionsPerHour, double mbPerSecond,
                             Double estimatedHours) {}

    @GetMapping("/history")
    public History history(@RequestParam(defaultValue = "DAILY") Period period) {
        Instant now = Instant.now();
        LocalDate current = period.start(now.atZone(DATABASE_ZONE).toLocalDate());
        LocalDate first = period.shift(current, -11);
        var buckets = new LinkedHashMap<LocalDate, long[]>();
        for (int i = 0; i < 12; i++) {
            buckets.put(period.shift(first, i), new long[2]);
        }
        db.query("""
            SELECT TRUNC(VERIFIED_AT) AS VERIFIED_DAY, COUNT(*), COALESCE(SUM(FILE_SIZE_BYTES),0)
            FROM (%s) V WHERE RN=1 AND VERIFIED_AT>=? AND VERIFIED_AT<=?
            GROUP BY TRUNC(VERIFIED_AT)
            """.formatted(FIRST_VERIFIED), rs -> {
                var totals = buckets.get(period.start(rs.getDate(1).toLocalDate()));
                totals[0] += rs.getLong(2);
                totals[1] += rs.getLong(3);
            }, Timestamp.from(first.atStartOfDay(DATABASE_ZONE).toInstant()), Timestamp.from(now));
        return new History(DATABASE_ZONE.getId(), buckets.entrySet().stream()
            .map(e -> new Bucket(e.getKey(), e.getValue()[0], e.getValue()[1])).toList());
    }

    @GetMapping("/throughput")
    public Throughput throughput() {
        Instant now = Instant.now();
        return db.queryForObject("""
            SELECT V.REVISIONS, V.BYTES, Q.REVISIONS, Q.BYTES FROM (
                SELECT COUNT(*) AS REVISIONS, COALESCE(SUM(FILE_SIZE_BYTES),0) AS BYTES
                FROM (%s) FIRST_SUCCESS WHERE RN=1 AND VERIFIED_AT>=? AND VERIFIED_AT<=?
            ) V CROSS JOIN (
                SELECT COUNT(*) AS REVISIONS, COALESCE(SUM(FILE_SIZE_BYTES),0) AS BYTES
                FROM (
                    SELECT C.STATUS, C.FILE_SIZE_BYTES, J.STATUS AS JOB_STATUS,
                           ROW_NUMBER() OVER (PARTITION BY C.DID ORDER BY C.ID DESC) AS RN
                    FROM MIG_CONTENT C JOIN MIG_JOB J ON J.ID=C.JOB_ID
                    WHERE C.STATUS<>'CANCELLED' AND J.STATUS<>'CANCELLED'
                ) L WHERE RN=1 AND JOB_STATUS IN ('READY','RUNNING','PAUSED')
                AND STATUS IN ('PENDING','RETRY_PENDING','IN_PROGRESS','VERIFYING')
            ) Q
            """.formatted(FIRST_VERIFIED), (rs, row) -> {
                long verified = rs.getLong(1);
                long bytes = rs.getLong(2);
                long queued = rs.getLong(3);
                long remainingBytes = rs.getLong(4);
                Double hours = queued == 0 ? Double.valueOf(0) : bytes > 0 && remainingBytes > 0
                    ? Double.valueOf(remainingBytes / (double) bytes) : null;
                return new Throughput(verified, bytes, queued, remainingBytes, verified,
                    bytes / 3_600_000_000d, hours);
            }, Timestamp.from(now.minusSeconds(3600)), Timestamp.from(now));
    }
}
