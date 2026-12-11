package com.wcc.migration;

import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:repository-metrics;MODE=Oracle")
@AutoConfigureMockMvc
class RepositoryMetricsTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;

    @Test void distinctVerificationAndQueueAtOneHundredThousandRevisions() throws Exception {
        db.update("""
            INSERT INTO MIG_JOB (ID, NAME, FROM_DATE, TO_DATE, SOURCE_RULE, TARGET_RULE, STATUS, CREATED_AT)
            VALUES ('archive','Archive',CURRENT_DATE,CURRENT_DATE,'FS','OCI','COMPLETED',CURRENT_TIMESTAMP),
                   ('queue','Queue',CURRENT_DATE,CURRENT_DATE,'FS','OCI','READY',CURRENT_TIMESTAMP),
                   ('duplicate','Duplicate',CURRENT_DATE,CURRENT_DATE,'FS','OCI','COMPLETED',CURRENT_TIMESTAMP)
            """);
        Timestamp verified = Timestamp.from(Instant.now().minusSeconds(30));
        db.update("""
            INSERT INTO MIG_CONTENT (JOB_ID,CONTENT_ID,DID,SOURCE_RULE,TARGET_RULE,FILE_SIZE_BYTES,STATUS,VERIFIED_AT)
            SELECT 'archive','simulated', X,'FS','OCI',100,'SUCCESS',?
            FROM SYSTEM_RANGE(1,75000)
            """, verified);
        db.update("""
            INSERT INTO MIG_CONTENT (JOB_ID,CONTENT_ID,DID,SOURCE_RULE,TARGET_RULE,FILE_SIZE_BYTES,STATUS)
            SELECT 'queue','simulated', X,'FS','OCI',100,'PENDING' FROM SYSTEM_RANGE(75001,100000)
            """);
        db.update("""
            INSERT INTO MIG_CONTENT (JOB_ID,CONTENT_ID,DID,SOURCE_RULE,TARGET_RULE,FILE_SIZE_BYTES,STATUS,VERIFIED_AT)
            VALUES ('duplicate','simulated',1,'FS','OCI',100,'SUCCESS',?),
                   ('duplicate','simulated',100001,'FS','OCI',200,'RECONCILE_REQUIRED',NULL),
                   ('duplicate','simulated',100002,'FS','OCI',200,'SKIPPED',NULL)
            """, Timestamp.from(Instant.now()));
        for (String period : new String[]{"DAILY", "WEEKLY", "MONTHLY"}) {
            mvc.perform(get("/api/v1/portfolio/history").param("period", period))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buckets.length()").value(12))
                .andExpect(jsonPath("$.buckets[0].verifiedRevisions").value(0))
                .andExpect(jsonPath("$.buckets[?(@.verifiedRevisions == 75000)].verifiedPrimaryBytes").value(7500000));
        }
        mvc.perform(get("/api/v1/portfolio/throughput"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.verifiedLastHour").value(75000))
            .andExpect(jsonPath("$.remainingRevisions").value(25000))
            .andExpect(jsonPath("$.remainingBytes").value(2500000))
            .andExpect(jsonPath("$.estimatedHours").value(org.hamcrest.Matchers.closeTo(1d / 3, 0.000001)));
        mvc.perform(get("/api/v1/portfolio/history").param("period", "yearly"))
            .andExpect(status().isBadRequest());
    }
}
