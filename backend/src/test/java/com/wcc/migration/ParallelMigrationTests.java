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

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:parallel;MODE=Oracle;DB_CLOSE_DELAY=-1","mig.workers=8","mig.retry-seconds=1"})
@AutoConfigureMockMvc
class ParallelMigrationTests {
 @Autowired MockMvc mvc;
 @Autowired ObjectMapper json;
 @Autowired JdbcTemplate db;
 private void await(String id,String expected)throws Exception{
  long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(90);
  while(System.nanoTime()<end){
   if(expected.equals(db.queryForObject("SELECT STATUS FROM MIG_JOB WHERE ID=?",String.class,id)))return;
   Thread.sleep(100);
  }
  fail("Job did not reach "+expected);
 }
 @Test void parallelMigrationAndPortfolioDeduplication()throws Exception{
  var response=mvc.perform(post("/api/v1/jobs").contentType(MediaType.APPLICATION_JSON).content("""
   {"name":"Parallel","fromDate":"2020-01-01","toDate":"2020-01-01","sourceRule":"FS","targetRule":"OCI"}
   """)).andExpect(status().isCreated()).andReturn();
  String id=json.readTree(response.getResponse().getContentAsString()).path("id").asText();
  mvc.perform(get("/api/v1/workers")).andExpect(status().isOk()).andExpect(jsonPath("$.capacity").value(8));
  mvc.perform(post("/api/v1/workers/limit").param("value","9")).andExpect(status().isBadRequest());
  mvc.perform(post("/api/v1/workers/limit").param("value","4")).andExpect(status().isOk()).andExpect(jsonPath("$.dispatchLimit").value(4));
  mvc.perform(post("/api/v1/jobs/"+id+"/discover")).andExpect(status().isAccepted());
  await(id,"READY");Thread.sleep(300);
  mvc.perform(post("/api/v1/jobs/"+id+"/actions/start")).andExpect(status().isAccepted());
  await(id,"COMPLETED");
  assertEquals(3L,db.queryForObject("SELECT COUNT(DISTINCT DID) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS='SUCCESS'",Long.class,id));
  assertEquals(4L,db.queryForObject("SELECT COUNT(*) FROM MIG_ATTEMPT",Long.class));
  mvc.perform(get("/api/v1/portfolio/progress").param("source","FS").param("target","OCI"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.verifiedRevisions").value(3)).andExpect(jsonPath("$.verifiedPrimaryBytes").value(6000000));
  mvc.perform(get("/api/v1/workers/details")).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").exists());
 }
}
