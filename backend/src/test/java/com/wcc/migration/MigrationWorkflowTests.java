package com.wcc.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:workflow;MODE=Oracle;DB_CLOSE_DELAY=-1","mig.retry-seconds=1"})
@AutoConfigureMockMvc
class MigrationWorkflowTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    private void await(String id,String expected) throws Exception {
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(25);
        while(System.nanoTime()<end){
            String state=db.queryForObject("SELECT STATUS FROM MIG_JOB WHERE ID=?",String.class,id);
            if(expected.equals(state))return;
            Thread.sleep(100);
        }
        fail("Job did not reach "+expected);
    }
    @Test void demoDiscoveryMigrationRetryAndReport() throws Exception {
        var response=mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Demo","fromDate":"2020-01-01","toDate":"2020-01-01","sourceRule":"FS","targetRule":"OCI"}
            """)).andExpect(status().isCreated()).andReturn();
        String id=json.readTree(response.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(post("/api/v1/jobs/"+id+"/discover")).andExpect(status().isAccepted());
        await(id,"READY");
        // Discovery worker may still be unwinding after the READY transaction.
        Thread.sleep(200);
        mvc.perform(get("/api/v1/jobs/"+id+"/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.states.PENDING").value(3));
        mvc.perform(post("/api/v1/jobs/"+id+"/actions/start")).andExpect(status().isAccepted());
        await(id,"COMPLETED");
        mvc.perform(get("/api/v1/jobs/"+id+"/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.states.SUCCESS").value(3));
        assertEquals(4L,db.queryForObject("SELECT COUNT(*) FROM MIG_ATTEMPT",Long.class));
        assertEquals(3L,db.queryForObject("SELECT COUNT(*) FROM MIG_INTEGRITY WHERE SOURCE_SHA256=DEST_SHA256 AND SOURCE_BYTES=DEST_BYTES",Long.class));
        assertEquals(6L,db.queryForObject("SELECT COUNT(*) FROM MIG_RENDITION_DIGEST WHERE SOURCE_SHA256=DEST_SHA256 AND SOURCE_BYTES=DEST_BYTES",Long.class));
        mvc.perform(get("/api/v1/jobs/"+id+"/metrics")).andExpect(status().isOk()).andExpect(jsonPath("$.verifiedLastHour").value(3));
        var report=mvc.perform(get("/api/v1/jobs/"+id+"/report.xlsx")).andExpect(status().isOk()).andReturn();
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(report.getResponse().getContentAsByteArray()))){
            assertEquals(5,book.getNumberOfSheets());assertEquals(4,book.getSheet("Revisions").getPhysicalNumberOfRows());
        }
        mvc.perform(get("/api/v1/admin/audit")).andExpect(status().isOk()).andExpect(jsonPath("$[0].actor").value("demo"));
        mvc.perform(get("/api/v1/jobs/"+id+"/report.csv")).andExpect(status().isOk()).andExpect(header().exists("Content-Disposition"));
    }
}
