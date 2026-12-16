package com.wcc.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wcc.migration.wcc.MigrationSettings;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:guided;MODE=Oracle;DB_CLOSE_DELAY=-1","mig.retry-seconds=1","mig.workers=4"})
@AutoConfigureMockMvc
class GuidedMigrationTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired com.wcc.migration.service.MigrationEngine engine;

    private void await(String id,String expected) throws InterruptedException {
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(40);
        while(System.nanoTime()<end){
            String status=db.queryForObject("SELECT STATUS FROM MIG_JOB WHERE ID=?",String.class,id);
            if(expected.equals(status)&&((Number)engine.workerMetrics().get("active")).intValue()==0)return;
            Thread.sleep(100);
        }
        fail("Job "+id+" did not settle in "+expected+": "+db.queryForObject("SELECT STATUS FROM MIG_JOB WHERE ID=?",String.class,id));
    }
    private String draft(LocalDate date) throws Exception {
        var result=mvc.perform(post("/api/v1/jobs/discovery-drafts").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(java.util.Map.of("name","Guided "+date,"fromDate",date.toString(),"toDate",date.toString(),"sourceRule","FileSystemRule"))))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
            .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }
    private org.springframework.test.web.servlet.ResultActions start(String id,String tier,long count) throws Exception {
        return mvc.perform(post("/api/v1/jobs/"+id+"/start-with-tier").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(java.util.Map.of("tier",tier,"eligibleCount",count))));
    }
    @Test void discoverBeforeTierAndStartAllDemoTiers() throws Exception {
        mvc.perform(get("/api/v1/environment")).andExpect(status().isOk())
            .andExpect(jsonPath("$.tierRules.Standard").value("DemoOCIStandard"))
            .andExpect(jsonPath("$.tierRules.InfrequentAccess").value("DemoOCIInfrequentAccess"))
            .andExpect(jsonPath("$.tierRules.Archive").value("DemoOCIArchive"));
        mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
            {"name":"Invalid","fromDate":"2021-01-01","toDate":"2021-01-01","sourceRule":"FileSystemRule","targetRule":"__MIG_TIER_PENDING__"}
            """)).andExpect(status().isBadRequest());
        LocalDate day=LocalDate.of(2021,1,1);
        for(String tier:List.of("Standard","InfrequentAccess","Archive")){
            String id=draft(day);
            start(id,tier,3).andExpect(status().isConflict());
            mvc.perform(post("/api/v1/jobs/"+id+"/discover")).andExpect(status().isAccepted());
            await(id,"READY");
            mvc.perform(get("/api/v1/jobs/"+id+"/summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$.states.PENDING").value(3));
            mvc.perform(post("/api/v1/jobs/"+id+"/actions/start")).andExpect(status().isConflict());
            start(id,"Unconfigured",3).andExpect(status().isBadRequest());
            start(id,tier,2).andExpect(status().isConflict());
            assertEquals(MigrationSettings.UNSELECTED_TARGET,db.queryForObject("SELECT TARGET_RULE FROM MIG_JOB WHERE ID=?",String.class,id));
            assertEquals(0L,db.queryForObject("SELECT COUNT(*) FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON A.MIG_CONTENT_ID=C.ID WHERE C.JOB_ID=?",Long.class,id));
            start(id,tier,3).andExpect(status().isAccepted());
            start(id,tier,3).andExpect(status().isConflict());
            await(id,"COMPLETED");
            assertEquals(3L,db.queryForObject("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=? AND TARGET_RULE=? AND STATUS='SUCCESS'",Long.class,id,"DemoOCI"+tier));
            day=day.plusDays(1);
        }
        // Already migrated simulated dates no longer match the filesystem source rule.
        String empty=draft(LocalDate.of(2021,1,1));
        mvc.perform(post("/api/v1/jobs/"+empty+"/discover")).andExpect(status().isAccepted());
        await(empty,"READY");
        assertEquals(0L,db.queryForObject("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=?",Long.class,empty));
        start(empty,"Archive",1).andExpect(status().isConflict());
    }
}
