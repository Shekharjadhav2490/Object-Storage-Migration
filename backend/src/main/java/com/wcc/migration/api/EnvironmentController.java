package com.wcc.migration.api;
import com.wcc.migration.wcc.MigrationSettings;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/environment")
public class EnvironmentController {
 private final MigrationSettings settings;
 private final org.springframework.jdbc.core.JdbcTemplate db;
 private final com.wcc.migration.wcc.WccGateway gateway;
 public EnvironmentController(MigrationSettings settings,org.springframework.jdbc.core.JdbcTemplate db,com.wcc.migration.wcc.WccGateway gateway){this.settings=settings;this.db=db;this.gateway=gateway;}
 @PostMapping("/test") public Map<String,Object> test(jakarta.servlet.http.HttpServletRequest request){
    if(!"ADMIN".equals(request.getAttribute("mig.role")))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
    long start=System.nanoTime();
    if(gateway instanceof com.wcc.migration.wcc.OracleWccGateway oracle){
        try{oracle.testConnection();}catch(RuntimeException e){throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,"WCC read probe failed");}
    }
    return Map.of("status",gateway.demo()?"SIMULATED":"CONNECTED","environment",settings.environment(),"elapsedMillis",java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
 }
 @GetMapping public Map<String,Object> info(){return Map.of("name",settings.environment(),"mode",settings.mode(),"liveMigrationEnabled",settings.live(),"workers",settings.workers(),"requestsPerSecond",settings.requestsPerSecond(),"tierRules",settings.tierRules(),"adminWorkflow",settings.adminWorkflow(),"locked",db.queryForObject("SELECT COUNT(*) FROM MIG_JOB WHERE STATUS IN ('RUNNING','PAUSED','DISCOVERING')",Long.class)>0 || db.queryForObject("SELECT COUNT(*) FROM MIG_CONTENT WHERE STATUS IN ('IN_PROGRESS','VERIFYING','RECONCILE_REQUIRED','VALIDATION_FAILED')",Long.class)>0);}
}
