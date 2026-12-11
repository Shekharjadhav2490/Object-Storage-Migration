package com.wcc.migration.api;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/v1/portfolio")
public class PortfolioController {
 private final JdbcTemplate db;
 public PortfolioController(JdbcTemplate db){this.db=db;}
 public record Range(LocalDate fromDate,LocalDate toDate){}
 @GetMapping("/plan")
 public List<Range> plan(@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(defaultValue="7") int days){
   if(from.isAfter(to)||days<1||days>366||from.getYear()<1900||to.getYear()>2200||ChronoUnit.DAYS.between(from,to)/days>=1000)
     throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid range or more than 1000 batches");
   List<Range> result=new ArrayList<>();
   for(LocalDate start=from;!start.isAfter(to);){
     LocalDate end=start.plusDays(days-1);if(end.isAfter(to))end=to;
     result.add(new Range(start,end));start=end.plusDays(1);
   }
   return result;
 }
 public record Progress(long discoveredRevisions,long verifiedRevisions,long verifiedPrimaryBytes,long unresolvedRevisions){}
 @GetMapping("/progress")
 public Progress progress(@RequestParam String source,@RequestParam String target){
   if(source.isBlank()||target.isBlank()||source.equals(target)||source.length()>100||target.length()>100)
     throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Distinct source and target rules required");
   return db.queryForObject("""
     SELECT COUNT(*),COALESCE(SUM(CASE WHEN STATUS='SUCCESS' THEN 1 ELSE 0 END),0),
     COALESCE(SUM(CASE WHEN STATUS='SUCCESS' THEN FILE_SIZE_BYTES ELSE 0 END),0),
     COALESCE(SUM(CASE WHEN STATUS IN ('FAILED','VALIDATION_FAILED','RECONCILE_REQUIRED') THEN 1 ELSE 0 END),0)
     FROM (SELECT STATUS,FILE_SIZE_BYTES,ROW_NUMBER() OVER(PARTITION BY DID ORDER BY ID DESC) AS RN
       FROM MIG_CONTENT WHERE SOURCE_RULE=? AND TARGET_RULE=?) X WHERE RN=1
     """,(r,n)->new Progress(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)),source,target);
 }
}
