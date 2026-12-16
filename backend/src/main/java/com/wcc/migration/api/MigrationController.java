package com.wcc.migration.api;

import com.wcc.migration.service.JobService;
import com.wcc.migration.wcc.MigrationSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class MigrationController {
    private final JobService jobs;
    private final com.wcc.migration.wcc.MigrationSettings settings;
    public MigrationController(JobService jobs, com.wcc.migration.wcc.MigrationSettings settings) { this.jobs = jobs; this.settings=settings; }

    public record CreateJob(
        @NotBlank @Size(max=200) String name,
        @NotNull LocalDate fromDate,
        @NotNull LocalDate toDate,
        @NotBlank @Size(max=100) String sourceRule,
        @NotBlank @Size(max=100) String targetRule) {}
    public record DiscoveryDraft(
        @NotBlank @Size(max=200) String name,
        @NotNull LocalDate fromDate,
        @NotNull LocalDate toDate,
        @NotBlank @Size(max=100) String sourceRule) {}
    public record Job(String id, String name, LocalDate fromDate, LocalDate toDate,
                      String sourceRule, String targetRule, String status, LocalDateTime createdAt) {}
    public record Dashboard(long totalJobs, long draftJobs, long totalRevisions,
                            long migrated, long failed, long pending, long inProgress,
                            long other, long verifiedBytes, boolean liveMigrationEnabled) {}

    @GetMapping("/health")
    public Map<String,Object> health() {
        jobs.checkDatabase();
        return Map.of("status","UP","database","UP","liveMigrationEnabled",settings.live(),"mode",settings.mode());
    }
    @GetMapping("/dashboard")
    public Dashboard dashboard() { return jobs.dashboard(); }

    @GetMapping("/jobs")
    public List<Job> list() { return jobs.list(); }

    @PostMapping("/jobs")
    @ResponseStatus(HttpStatus.CREATED)
    public Job create(@Valid @RequestBody CreateJob request) {
        validateDates(request.fromDate(),request.toDate());
        if(!settings.allowed(request.sourceRule().strip(),request.targetRule().strip()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Storage rules are not allowlisted");
        if (request.sourceRule().strip().equalsIgnoreCase(request.targetRule().strip()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Source and target rules must differ");
        return jobs.create(request);
    }
    @PostMapping("/jobs/discovery-drafts")
    @ResponseStatus(HttpStatus.CREATED)
    public Job createDiscoveryDraft(@Valid @RequestBody DiscoveryDraft request) {
        validateDates(request.fromDate(),request.toDate());
        if(!settings.sourceAllowed(request.sourceRule().strip()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Source storage rule is not allowlisted");
        return jobs.create(new CreateJob(request.name(),request.fromDate(),request.toDate(),
            request.sourceRule(),MigrationSettings.UNSELECTED_TARGET));
    }
    private void validateDates(LocalDate from,LocalDate to){
        if(from.isAfter(to))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"From date must not be after to date");
        if(from.getYear()<1900||to.getYear()>2100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Dates must be between 1900 and 2100");
    }
}
