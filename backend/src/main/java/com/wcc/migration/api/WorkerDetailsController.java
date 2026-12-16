package com.wcc.migration.api;
import com.wcc.migration.service.MigrationEngine;
import java.util.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/workers")
public class WorkerDetailsController {
 private final MigrationEngine engine;
 public WorkerDetailsController(MigrationEngine engine){this.engine=engine;}
 @GetMapping("/details") public List<Map<String,Object>> details(){return engine.workerDetails();}
}
