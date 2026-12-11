package com.wcc.migration.api;

import com.wcc.migration.wcc.MigrationSettings;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class MonitoringController {
    private final JdbcTemplate db;
    private final MigrationSettings settings;
    private final com.wcc.migration.service.MigrationEngine engine;
    public MonitoringController(JdbcTemplate db,MigrationSettings settings,com.wcc.migration.service.MigrationEngine engine){this.db=db;this.settings=settings;this.engine=engine;}
    @GetMapping("/workers") Map<String,Object> workers(){return engine.workerMetrics();}
    @PostMapping("/workers/limit") Map<String,Object> limit(@RequestParam int value,jakarta.servlet.http.HttpServletRequest request){
        if(!"ADMIN".equals(request.getAttribute("mig.role")))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Admin required");
        engine.dispatchLimit(value);return engine.workerMetrics();
    }
    @GetMapping("/session")
    Map<String,Object> session(HttpServletRequest request){return Map.of("role",request.getAttribute("mig.role"),"actor",request.getAttribute("mig.actor"),"notificationsEnabled",settings.notifications());}
    public record Rate(long verifiedLastHour,long bytesLastHour,long remainingBytes,double mbPerSecond,Double estimatedHours){}
    @GetMapping("/jobs/{id}/metrics")
    Rate metrics(@PathVariable String id){
        if(db.queryForObject("SELECT COUNT(*) FROM MIG_JOB WHERE ID=?",Long.class,id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Job not found");
        var recent=db.queryForObject("""
            SELECT COUNT(*),COALESCE(SUM(FILE_SIZE_BYTES),0) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS='SUCCESS' AND VERIFIED_AT>=?
            """,(r,n)->new long[]{r.getLong(1),r.getLong(2)},id,Timestamp.from(Instant.now().minus(1,ChronoUnit.HOURS)));
        long remaining=db.queryForObject("SELECT COALESCE(SUM(FILE_SIZE_BYTES),0) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS IN ('PENDING','RETRY_PENDING','IN_PROGRESS','VERIFYING')",Long.class,id);
        return new Rate(recent[0],recent[1],remaining,recent[1]/3600d/1e6,recent[1]>0?remaining/(double)recent[1]:null);
    }
    @GetMapping("/jobs/{id}/notifications")
    List<Map<String,Object>> notifications(@PathVariable String id){
        return db.query("""
            SELECT N.EVENT_ID,E.EVENT_TYPE,N.STATUS,N.CREATED_AT,N.SENT_AT,N.ERROR_CODE
            FROM MIG_NOTIFICATION N JOIN MIG_JOB_EVENT E ON E.ID=N.EVENT_ID WHERE E.JOB_ID=?
            ORDER BY N.EVENT_ID DESC FETCH FIRST 100 ROWS ONLY
            """,(r,n)->{
                Map<String,Object> out=new LinkedHashMap<>();
                out.put("eventId",r.getLong(1));out.put("eventType",r.getString(2));out.put("status",r.getString(3));
                out.put("createdAt",r.getTimestamp(4).toInstant().toString());
                var sent=r.getTimestamp(5);out.put("sentAt",sent==null?null:sent.toInstant().toString());out.put("errorCode",r.getString(6));return out;
            },id);
    }
    @GetMapping("/admin/audit")
    List<Map<String,Object>> audit(){
        return db.query("SELECT ACTOR,ACTOR_ROLE,ACTION_PATH,HTTP_STATUS,CREATED_AT FROM MIG_OPERATOR_AUDIT ORDER BY ID DESC FETCH FIRST 100 ROWS ONLY",(r,n)->{
            Map<String,Object> out=new LinkedHashMap<>();out.put("actor",r.getString(1));out.put("role",r.getString(2));out.put("action",r.getString(3));out.put("httpStatus",r.getObject(4));out.put("createdAt",r.getTimestamp(5).toInstant().toString());return out;
        });
    }
}
