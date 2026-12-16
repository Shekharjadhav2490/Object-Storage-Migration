package com.wcc.migration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.BeforeEach;

@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:migrationtest;MODE=Oracle;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class MigrationApplicationTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @BeforeEach void reset() {
        db.update("DELETE FROM MIG_ATTEMPT");
        db.update("DELETE FROM MIG_CONTENT");
        db.update("DELETE FROM MIG_JOB");
    }
    @Test void healthAndEmptyDashboard() throws Exception {
        mvc.perform(get("/api/v1/health")).andExpect(status().isOk())
            .andExpect(jsonPath("$.liveMigrationEnabled").value(false));
        mvc.perform(get("/api/v1/dashboard")).andExpect(status().isOk())
            .andExpect(jsonPath("$.migrated").value(0));
    }
    @Test void draftIsPersistedAndDoesNotClaimMigration() throws Exception {
        mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Historical pilot","fromDate":"2020-01-01","toDate":"2020-12-31","sourceRule":"FileSystem","targetRule":"ObjectStorage"}
            """)).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(get("/api/v1/jobs")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].name").value("Historical pilot"));
        mvc.perform(get("/api/v1/dashboard")).andExpect(status().isOk())
            .andExpect(jsonPath("$.draftJobs").value(1)).andExpect(jsonPath("$.totalRevisions").value(0));
    }
    @Test void rejectsInvalidDateRange() throws Exception {
        mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Invalid","fromDate":"2020-12-31","toDate":"2020-01-01","sourceRule":"FS","targetRule":"OCI"}
            """)).andExpect(status().isBadRequest());
    }
    @Test void rejectsSameRules() throws Exception {
        mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Invalid","fromDate":"2020-01-01","toDate":"2020-12-31","sourceRule":"FS","targetRule":"fs"}
            """)).andExpect(status().isBadRequest());
    }
}
