package com.wcc.migration.api;
import com.wcc.migration.wcc.MigrationSettings;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/environment")
public class EnvironmentController {
 private final MigrationSettings settings;
 public EnvironmentController(MigrationSettings settings){this.settings=settings;}
 @GetMapping public Map<String,Object> info(){return Map.of("name",settings.environment(),"mode",settings.mode(),"liveMigrationEnabled",settings.live(),"workers",settings.workers(),"requestsPerSecond",settings.requestsPerSecond());}
}
