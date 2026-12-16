package com.wcc.migration.api;

import com.wcc.migration.service.MigrationEngine;
import com.wcc.migration.wcc.MigrationSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class OperationsController {
    private final MigrationEngine engine;
    private final JdbcTemplate db;
    private final MigrationSettings settings;
    private static final Set<String> STATES=Set.of("PENDING","IN_PROGRESS","VERIFYING","SUCCESS","FAILED","RETRY_PENDING","SKIPPED","RECONCILE_REQUIRED","VALIDATION_FAILED","CANCELLED");
    public OperationsController(MigrationEngine engine,JdbcTemplate db,MigrationSettings settings){
        this.engine=engine;this.db=db;this.settings=settings;
    }
    @GetMapping("/settings")
    Map<String,Object> settings(){return Map.of("mode",settings.mode(),"liveMigrationEnabled",settings.live(),"workers",settings.workers(),"maxRevisions",settings.maxRevisions(),"retrySeconds",settings.retrySeconds(),"windowStartUtc",settings.windowStart(),"windowEndUtc",settings.windowEnd(),"windowOpen",settings.windowOpen(),"maxChecksumBytes",settings.maxChecksumBytes());}
    @PostMapping("/jobs/{id}/discover")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void discover(@PathVariable String id){engine.discover(id);}
    public record StartWithTier(@NotBlank String tier,@NotNull @Positive Long eligibleCount){}
    @PostMapping("/jobs/{id}/start-with-tier")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void startWithTier(@PathVariable String id,@Valid @RequestBody StartWithTier request){
        engine.startWithTier(id,request.tier(),request.eligibleCount());
    }
    @PostMapping("/jobs/{id}/actions/{action}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void action(@PathVariable String id,@PathVariable String action){engine.action(id,action);}
    @PostMapping("/jobs/{id}/items/{item}/reconcile")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void reconcile(@PathVariable String id,@PathVariable long item){engine.reconcile(id,item);}
    private void exists(String id){
        if(db.queryForObject("SELECT COUNT(*) FROM MIG_JOB WHERE ID=?",Long.class,id)==0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Job not found");
    }
    @GetMapping("/jobs/{id}/summary")
    Map<String,Object> summary(@PathVariable String id){
        exists(id);
        var out=new LinkedHashMap<String,Object>();
        out.put("uniqueContentIds",db.queryForObject("SELECT COUNT(DISTINCT CONTENT_ID) FROM MIG_CONTENT WHERE JOB_ID=?",Long.class,id));
        out.put("logicalBytes",db.queryForObject("SELECT COALESCE(SUM(FILE_SIZE_BYTES),0) FROM MIG_CONTENT WHERE JOB_ID=?",Long.class,id));
        out.put("verifiedBytes",db.queryForObject("SELECT COALESCE(SUM(FILE_SIZE_BYTES),0) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS='SUCCESS'",Long.class,id));
        var states=new LinkedHashMap<String,Long>();
        db.query("SELECT STATUS,COUNT(*) N FROM MIG_CONTENT WHERE JOB_ID=? GROUP BY STATUS",
            r->{states.put(r.getString(1),r.getLong(2));},id);
        out.put("states",states);return out;
    }
    public record Item(long id,long did,String contentId,String revision,String contentDate,String sourceRule,String targetRule,long bytes,String status,Integer httpStatus,String errorCode,String errorMessage,int attempts){}
    public record Page(long total,int offset,int limit,List<Item> items){}
    public record Attempt(int attempt,String startedAt,String endedAt,Integer httpStatus,String errorCode,String errorMessage){}
    public record Event(String type,String detail,String createdAt){}
    private String time(ResultSet r,String col)throws SQLException{
        var t=r.getTimestamp(col);return t==null?null:t.toInstant().toString();
    }
    private Item item(ResultSet r,int n)throws SQLException{
        return new Item(r.getLong("ID"),r.getLong("DID"),r.getString("CONTENT_ID"),r.getString("REVISION_LABEL"),
            time(r,"CONTENT_DATE"),r.getString("SOURCE_RULE"),r.getString("TARGET_RULE"),r.getLong("FILE_SIZE_BYTES"),r.getString("STATUS"),
            r.getObject("HTTP_STATUS",Integer.class),r.getString("ERROR_CODE"),r.getString("ERROR_MESSAGE"),r.getInt("ATTEMPTS"));
    }
    @GetMapping("/jobs/{id}/items")
    Page items(@PathVariable String id,@RequestParam(defaultValue="") String status,
               @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="50") int limit){
        exists(id);
        if(!status.isEmpty()&&!STATES.contains(status)||offset<0||limit<1||limit>1000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid status or pagination");
        String where=" WHERE C.JOB_ID=?";var args=new ArrayList<Object>();args.add(id);
        if(!status.isEmpty()){where+=" AND C.STATUS=?";args.add(status);}
        long total=db.queryForObject("SELECT COUNT(*) FROM MIG_CONTENT C"+where,Long.class,args.toArray());
        args.add(offset);args.add(limit);
        var rows=db.query("""
            SELECT C.*,A.HTTP_STATUS,A.ERROR_CODE,A.ERROR_MESSAGE,COALESCE(A.ATTEMPT_NO,0) ATTEMPTS
            FROM MIG_CONTENT C LEFT JOIN MIG_ATTEMPT A ON A.MIG_CONTENT_ID=C.ID
              AND A.ATTEMPT_NO=(SELECT MAX(B.ATTEMPT_NO) FROM MIG_ATTEMPT B WHERE B.MIG_CONTENT_ID=C.ID)
            """+where+" ORDER BY C.ID OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",this::item,args.toArray());
        return new Page(total,offset,limit,rows);
    }
    @GetMapping("/jobs/{id}/items/{item}/attempts")
    List<Attempt> attempts(@PathVariable String id,@PathVariable long item){
        exists(id);
        return db.query("""
            SELECT A.* FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON C.ID=A.MIG_CONTENT_ID
            WHERE C.JOB_ID=? AND C.ID=? ORDER BY A.ATTEMPT_NO DESC FETCH FIRST 100 ROWS ONLY
            """,(r,n)->new Attempt(r.getInt("ATTEMPT_NO"),time(r,"STARTED_AT"),time(r,"ENDED_AT"),
            r.getObject("HTTP_STATUS",Integer.class),r.getString("ERROR_CODE"),r.getString("ERROR_MESSAGE")),id,item);
    }
    public record Integrity(String sourceSha256,String destinationSha256,long sourceBytes,Long destinationBytes,String sourceReadAt,String destinationReadAt,boolean match){}
    @GetMapping("/jobs/{id}/items/{item}/integrity")
    ResponseEntity<Integrity> integrity(@PathVariable String id,@PathVariable long item){
        exists(id);
        var rows=db.query("""
            SELECT I.* FROM MIG_INTEGRITY I JOIN MIG_CONTENT C ON C.ID=I.MIG_CONTENT_ID
            WHERE C.JOB_ID=? AND C.ID=?
            """,(r,n)->new Integrity(r.getString("SOURCE_SHA256"),r.getString("DEST_SHA256"),r.getLong("SOURCE_BYTES"),
            r.getObject("DEST_BYTES",Long.class),time(r,"SOURCE_READ_AT"),time(r,"DEST_READ_AT"),
            r.getString("SOURCE_SHA256").equals(r.getString("DEST_SHA256"))&&r.getLong("SOURCE_BYTES")==r.getLong("DEST_BYTES")),id,item);
        return rows.isEmpty()?ResponseEntity.noContent().build():ResponseEntity.ok(rows.getFirst());
    }
    @GetMapping("/jobs/{id}/items/{item}/renditions")
    List<Map<String,Object>> renditions(@PathVariable String id,@PathVariable long item){
        exists(id);
        return db.query("""
            SELECT D.* FROM MIG_RENDITION_DIGEST D JOIN MIG_CONTENT C ON C.ID=D.MIG_CONTENT_ID
            WHERE C.JOB_ID=? AND C.ID=? ORDER BY D.RENDITION_KEY
            """,(r,n)->{
                Map<String,Object> out=new LinkedHashMap<>();
                out.put("rendition",r.getString("RENDITION_KEY"));out.put("sourceSha256",r.getString("SOURCE_SHA256"));
                out.put("destinationSha256",r.getString("DEST_SHA256"));out.put("sourceBytes",r.getLong("SOURCE_BYTES"));
                out.put("destinationBytes",r.getObject("DEST_BYTES"));out.put("checkedAt",time(r,"VERIFIED_AT"));
                out.put("match",r.getString("SOURCE_SHA256").equals(r.getString("DEST_SHA256"))&&r.getLong("SOURCE_BYTES")==r.getLong("DEST_BYTES"));
                return out;
            },id,item);
    }
    @GetMapping("/jobs/{id}/events")
    List<Event> events(@PathVariable String id){
        exists(id);return db.query("SELECT EVENT_TYPE,DETAIL,CREATED_AT FROM MIG_JOB_EVENT WHERE JOB_ID=? ORDER BY ID DESC FETCH FIRST 100 ROWS ONLY",
            (r,n)->new Event(r.getString(1),r.getString(2),time(r,"CREATED_AT")),id);
    }
    private String csv(Object value){
        String s=value==null?"":value.toString();
        String stripped=s.stripLeading();
        if(!stripped.isEmpty()&&"=+-@\t\r".indexOf(stripped.charAt(0))>=0)s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }
    @GetMapping("/jobs/{id}/report.csv")
    ResponseEntity<String> report(@PathVariable String id,@RequestParam(defaultValue="") String status,
                                  @RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="1000") int limit){
        Page page=items(id,status,offset,limit);
        StringBuilder b=new StringBuilder("dID,Content ID,Revision,Content date,Source rule,Target rule,Logical bytes,Status,HTTP status,Error code,Error details,Attempts\r\n");
        for(Item i:page.items()){
            Object[] cells={i.did(),i.contentId(),i.revision(),i.contentDate(),i.sourceRule(),i.targetRule(),i.bytes(),i.status(),i.httpStatus(),i.errorCode(),i.errorMessage(),i.attempts()};
            b.append(String.join(",",Arrays.stream(cells).map(this::csv).toList())).append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=migration-report-"+offset+".csv")
            .header("X-Total-Records",Long.toString(page.total())).contentType(MediaType.parseMediaType("text/csv; charset=UTF-8")).body(b.toString());
    }
}
