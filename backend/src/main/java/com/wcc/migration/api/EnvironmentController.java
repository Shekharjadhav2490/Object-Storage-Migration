package com.wcc.migration.api;
import com.wcc.migration.wcc.MigrationSettings;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/environment")
public class EnvironmentController {
 private final MigrationSettings settings;
 private final org.springframework.jdbc.core.JdbcTemplate db;
 public EnvironmentController(MigrationSettings settings,org.springframework.jdbc.core.JdbcTemplate db){this.settings=settings;this.db=db;}
 @GetMapping public Map<String,Object> info(){return Map.of("name",settings.environment(),"mode",settings.mode(),"liveMigrationEnabled",settings.live(),"workers",settings.workers(),"requestsPerSecond",settings.requestsPerSecond(),"tierRules",settings.tierRules(),"locked",db.queryForObject("SELECT COUNT(*) FROM MIG_JOB WHERE STATUS IN ('RUNNING','PAUSED','DISCOVERING')",Long.class)>0 || db.queryForObject("SELECT COUNT(*) FROM MIG_CONTENT WHERE STATUS IN ('IN_PROGRESS','VERIFYING','RECONCILE_REQUIRED','VALIDATION_FAILED')",Long.class)>0);}
}
