package com.wcc.migration.service;

import com.wcc.migration.wcc.*;
import com.wcc.migration.wcc.WccGateway.Revision;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
public class MigrationEngine {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(MigrationEngine.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final WccGateway gateway;
    private final MigrationSettings settings;
    private final String owner=UUID.randomUUID().toString();
    private final ExecutorService pool;
    private boolean closing=false;
    private EnvironmentLease environmentLease;
    private int active=0, consecutiveTransient=0;
    private int dispatchLimit;
    private final Map<String,WorkerStat> workerStats=new TreeMap<>();
    private static final class WorkerStat {boolean busy;long tasks,totalMillis;}
    private synchronized void workerStarted(String name){workerStats.computeIfAbsent(name,k->new WorkerStat()).busy=true;}
    private synchronized void workerEnded(String name,long started){var w=workerStats.get(name);w.busy=false;w.tasks++;w.totalMillis+=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);}
    public synchronized List<Map<String,Object>> workerDetails(){return workerStats.entrySet().stream().map(e->Map.<String,Object>of("name",e.getKey(),"busy",e.getValue().busy,"settled",e.getValue().tasks,"averageMillis",e.getValue().tasks==0?0:e.getValue().totalMillis/e.getValue().tasks)).toList();}
    private final java.util.concurrent.atomic.LongAdder settledTasks=new java.util.concurrent.atomic.LongAdder();
    public synchronized Map<String,Object> workerMetrics(){
        var runtime=Runtime.getRuntime();
        return Map.of("capacity",settings.workers(),"dispatchLimit",dispatchLimit,"active",active,"available",Math.max(0,dispatchLimit-active),"settledTasks",settledTasks.sum(),"requestsPerSecond",settings.requestsPerSecond(),"heapUsedBytes",runtime.totalMemory()-runtime.freeMemory(),"heapMaxBytes",runtime.maxMemory());
    }
    public synchronized void dispatchLimit(int limit){
        if(limit<1||limit>settings.workers())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"Worker limit outside startup capacity");
        dispatchLimit=limit;
    }
    public MigrationEngine(JdbcTemplate db,TransactionTemplate tx,WccGateway gateway,MigrationSettings settings){
        this.db=db;this.tx=tx;this.gateway=gateway;this.settings=settings;
        this.dispatchLimit=settings.workers();
        this.pool=Executors.newFixedThreadPool(settings.workers(),Thread.ofPlatform().name("migration-worker-",1).factory());
    }
    private Timestamp now(){return Timestamp.from(Instant.now());}
    private long count(String sql,Object... args){return db.queryForObject(sql,Long.class,args);}
    private ResponseStatusException conflict(String message){return new ResponseStatusException(HttpStatus.CONFLICT,message);}
    @PostConstruct void acquire(){
        if(settings.adminWorkflow())environmentLease=EnvironmentLease.acquire(settings.coordinatorPath(),settings.environment());
        try{
        try{db.update("INSERT INTO MIG_RUNTIME (ID,RUN_MODE) VALUES (1,?)",settings.mode());}
        catch(DuplicateKeyException ignored){}
        // Acquisition and recovery must commit together.
        tx.executeWithoutResult(s->{
            if(db.update("UPDATE MIG_RUNTIME SET OWNER_ID=? WHERE ID=1 AND OWNER_ID IS NULL AND RUN_MODE=?",owner,settings.mode())!=1)
                throw new IllegalStateException("Database belongs to another mode or migration instance; follow documented offline recovery");
            // Bind the entire utility schema to one immutable environment and endpoint.
            var bindings=db.query("SELECT ENV_NAME,ENDPOINT_ID FROM MIG_ENV_BINDING WHERE ID=1",(r,n)->List.of(r.getString(1),r.getString(2)));
            if(bindings.isEmpty()){
                if(settings.real()&&count("SELECT COUNT(*) FROM MIG_JOB")>0)throw new IllegalStateException("Existing real migration history requires reviewed offline environment binding");
                db.update("INSERT INTO MIG_ENV_BINDING(ID,ENV_NAME,ENDPOINT_ID) VALUES(1,?,?)",settings.environment(),settings.endpointIdentity());
            }else if(!bindings.getFirst().equals(List.of(settings.environment(),settings.endpointIdentity())))throw new IllegalStateException("Utility schema environment or WCC endpoint mismatch");
            // Previous requests may have reached WCC. Never assume they failed.
            db.update("UPDATE MIG_ATTEMPT SET ENDED_AT=?, ERROR_CODE='INTERRUPTED', ERROR_MESSAGE='Prior process stopped; reconcile before retry' WHERE ENDED_AT IS NULL",now());
            db.update("UPDATE MIG_CONTENT SET STATUS='RECONCILE_REQUIRED' WHERE STATUS IN ('IN_PROGRESS','VERIFYING')");
            db.update("UPDATE MIG_JOB SET STATUS='PAUSED' WHERE STATUS='RUNNING'");
            db.update("UPDATE MIG_JOB SET STATUS='FAILED' WHERE STATUS='DISCOVERING'");
        });
        }catch(RuntimeException ex){if(environmentLease!=null)environmentLease.close(false);throw ex;}
    }
    @PreDestroy void stop(){
        synchronized(this){closing=true;pool.shutdown();}
        try{
            if(pool.awaitTermination(30,TimeUnit.SECONDS)){
                boolean safe=count("SELECT COUNT(*) FROM MIG_JOB WHERE STATUS IN ('RUNNING','PAUSED','DISCOVERING')")==0 && count("SELECT COUNT(*) FROM MIG_CONTENT WHERE STATUS IN ('IN_PROGRESS','VERIFYING','RECONCILE_REQUIRED','VALIDATION_FAILED')")==0;
                db.update("UPDATE MIG_RUNTIME SET OWNER_ID=NULL WHERE ID=1 AND OWNER_ID=?",owner);
                if(environmentLease!=null)environmentLease.close(safe);
            }
            else {
                LOG.warn("Worker drain timed out; runtime guard retained for offline recovery");
                pool.shutdownNow();
            }
        }catch(InterruptedException e){
            LOG.warn("Worker drain interrupted; runtime guard retained for offline recovery");
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
    }
    private record JobRow(String id,LocalDate from,LocalDate to,String source,String target,String status){}
    private JobRow job(String id){
        var rows=db.query("SELECT ID,FROM_DATE,TO_DATE,SOURCE_RULE,TARGET_RULE,STATUS FROM MIG_JOB WHERE ID=?",
            (r,n)->new JobRow(r.getString(1),r.getDate(2).toLocalDate(),r.getDate(3).toLocalDate(),r.getString(4),r.getString(5),r.getString(6)),id);
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Job not found");
        return rows.getFirst();
    }
    private void event(String id,String type,String detail){
        db.update("INSERT INTO MIG_JOB_EVENT(JOB_ID,EVENT_TYPE,DETAIL,CREATED_AT) VALUES(?,?,?,?)",id,type,detail,now());
        if(settings.notifications()&&Set.of("JOB_FINISHED","DISCOVERY_FAILED","CIRCUIT_PAUSED","RECONCILED","CANCELLED").contains(type)){
            db.update("""
                INSERT INTO MIG_NOTIFICATION(EVENT_ID,STATUS,CREATED_AT)
                SELECT MAX(ID),'PENDING',? FROM MIG_JOB_EVENT WHERE JOB_ID=? AND EVENT_TYPE=?
                """,now(),id,type);
        }
    }
    private void status(String id,String state){db.update("UPDATE MIG_JOB SET STATUS=? WHERE ID=?",state,id);}
    private void noOther(String id){
        if(count("SELECT COUNT(*) FROM MIG_JOB WHERE ID<>? AND STATUS IN ('RUNNING','DISCOVERING','PAUSED')",id)>0)
            throw conflict("Another active or paused job must be completed or cancelled first");
    }
    private void idle(){
        if(closing||active>0)throw conflict("Wait for in-flight work to settle before this action");
    }
    public synchronized void discover(String id){
        idle();JobRow j=job(id);noOther(id);
        boolean unassignedReady="READY".equals(j.status())&&MigrationSettings.UNSELECTED_TARGET.equals(j.target());
        if((!Set.of("DRAFT","FAILED").contains(j.status())&&!unassignedReady)||
           count("SELECT COUNT(*) FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON C.ID=A.MIG_CONTENT_ID WHERE C.JOB_ID=?",id)>0)
            throw conflict("Only an unexecuted draft, unassigned preview or failed discovery may be rediscovered");
        if(MigrationSettings.UNSELECTED_TARGET.equals(j.target()) ? !settings.sourceAllowed(j.source())
            : !settings.allowed(j.source(),j.target()))throw conflict("Storage rules not allowlisted");
        tx.executeWithoutResult(s->{
            db.update("DELETE FROM MIG_CONTENT WHERE JOB_ID=?",id);
            status(id,"DISCOVERING");event(id,"DISCOVERY_STARTED","Read-only discovery; no storage changes");
        });
        submit(()->runDiscovery(j));
    }
    private void runDiscovery(JobRow j){
        try{
            int[] n={0};
            gateway.discover(j.from(),j.to(),j.source(),r->{
                if(++n[0]>settings.maxRevisions())throw new WccFailure(null,"DISCOVERY_LIMIT","Revision safety limit reached; narrow date range",false);
                db.update("INSERT INTO MIG_CONTENT(JOB_ID,CONTENT_ID,DID,REVISION_LABEL,CONTENT_DATE,SOURCE_RULE,TARGET_RULE,FILE_SIZE_BYTES,STATUS) VALUES(?,?,?,?,?,?,?,?,?)",
                    j.id(),r.contentId(),r.did(),r.revision(),Timestamp.valueOf(r.date().atStartOfDay()),r.rule(),j.target(),r.bytes(),"PENDING");
            });
            tx.executeWithoutResult(s->{status(j.id(),"READY");event(j.id(),"DISCOVERY_COMPLETED",n[0]+" eligible revision entries");});
        }catch(RuntimeException e){
            tx.executeWithoutResult(s->{status(j.id(),"FAILED");event(j.id(),"DISCOVERY_FAILED",safe(e));});
        }
    }
    private String safe(RuntimeException e){
        if(e instanceof WccFailure w)return w.code+": "+w.getMessage();
        return "INTERNAL: "+e.getClass().getSimpleName()+"; consult restricted server logs";
    }
    // Keep assignment and the existing guarded start in one transaction. A rejected
    // start must leave the manifest unassigned and available for review.
    public synchronized void startWithTier(String id,String tier,long expectedCount){
        idle();JobRow j=job(id);noOther(id);
        if(!"READY".equals(j.status())||!MigrationSettings.UNSELECTED_TARGET.equals(j.target()))
            throw conflict("Only a ready, unassigned discovery can select a destination tier");
        String target=settings.tierRules().get(tier);
        if(target==null||!settings.allowed(j.source(),target)||j.source().equalsIgnoreCase(target))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Destination tier is not configured for this source rule");
        long total=count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=?",id);
        if(expectedCount<=0||total!=expectedCount||count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS='PENDING' AND TARGET_RULE=?",id,MigrationSettings.UNSELECTED_TARGET)!=total)
            throw conflict("Eligible manifest changed or is empty; refresh discovery before starting");
        tx.executeWithoutResult(s->{
            db.update("UPDATE MIG_JOB SET TARGET_RULE=? WHERE ID=?",target,id);
            db.update("UPDATE MIG_CONTENT SET TARGET_RULE=? WHERE JOB_ID=?",target,id);
            event(id,"TIER_SELECTED",tier+" ("+target+")");
            action(id,"start");
        });
    }
    public synchronized void action(String id,String action){
        JobRow j=job(id);
        switch(action){
            case "start","resume" -> {
                idle();noOther(id);
                if(!Set.of("READY","PAUSED").contains(j.status()))throw conflict("Job must be ready or paused");
                if(!gateway.demo()&&!settings.live())throw conflict("Real WCC writes disabled; discovery only");
                if(MigrationSettings.UNSELECTED_TARGET.equals(j.target()))throw conflict("Select a destination tier before starting");
                if(!settings.allowed(j.source(),j.target()))throw conflict("Storage rules not allowlisted");
                if(count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=?",id)>settings.maxRevisions())throw conflict("Job exceeds configured safety limit");
                if(count("""
                    SELECT COUNT(*) FROM MIG_CONTENT C JOIN MIG_CONTENT P ON C.DID=P.DID AND C.JOB_ID<>P.JOB_ID
                    WHERE C.JOB_ID=? AND C.STATUS IN ('PENDING','RETRY_PENDING')
                    AND P.STATUS IN ('RECONCILE_REQUIRED','VALIDATION_FAILED','IN_PROGRESS','VERIFYING')
                    """,id)>0)throw conflict("An overlapping job has unresolved outcomes for these revisions; reconcile it first");
                consecutiveTransient=0;tx.executeWithoutResult(s->{status(id,"RUNNING");event(id,"RUNNING","Operator started or resumed");});
            }
            case "pause" -> {
                if(!"RUNNING".equals(j.status()))throw conflict("Job is not running");
                tx.executeWithoutResult(s->{status(id,"PAUSED");event(id,"PAUSED","No new work dispatched; in-flight requests settle");});
            }
            case "cancel" -> {
                idle();
                if(!Set.of("DRAFT","READY","PAUSED","FAILED").contains(j.status()))throw conflict("Pause running job before cancellation");
                tx.executeWithoutResult(s->{db.update("UPDATE MIG_CONTENT SET STATUS='CANCELLED' WHERE JOB_ID=? AND STATUS IN ('PENDING','RETRY_PENDING')",id);
                    status(id,"CANCELLED");event(id,"CANCELLED","Unstarted items cancelled; prior outcomes retained");});
            }
            case "retry" -> {
                idle();noOther(id);
                if(!Set.of("COMPLETED_WITH_ERRORS","PAUSED").contains(j.status()))throw conflict("Pause job or wait for completion first");
                tx.executeWithoutResult(s->{
                    int changed=db.update("UPDATE MIG_CONTENT SET STATUS='PENDING' WHERE JOB_ID=? AND STATUS='FAILED'",id);
                    if(changed==0)throw conflict("No definite pre-write failures to retry");
                    status(id,"PAUSED");event(id,"RETRY_PREPARED",changed+" definite pre-write failures reset; resume explicitly");
                });
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown action");
        }
    }
    private record Work(long id,String jobId,Revision revision,String target,int attempt){}
    private Work work(ResultSet r,int row)throws SQLException{
        return new Work(r.getLong("ID"),r.getString("JOB_ID"),new Revision(r.getLong("DID"),r.getString("CONTENT_ID"),
            r.getString("REVISION_LABEL"),r.getTimestamp("CONTENT_DATE").toLocalDateTime().toLocalDate(),r.getString("SOURCE_RULE"),r.getLong("FILE_SIZE_BYTES")),
            r.getString("TARGET_RULE"),r.getInt("ATTEMPTS")+1);
    }
    private static final String WORK_SQL="SELECT C.*, (SELECT COUNT(*) FROM MIG_ATTEMPT A WHERE A.MIG_CONTENT_ID=C.ID) ATTEMPTS FROM MIG_CONTENT C ";
    private Work claim(String id){
        return tx.execute(s->{
            var rows=db.query(WORK_SQL+"""
                WHERE C.JOB_ID=? AND (C.STATUS='PENDING' OR (C.STATUS='RETRY_PENDING' AND
                  (SELECT MAX(A.ENDED_AT) FROM MIG_ATTEMPT A WHERE A.MIG_CONTENT_ID=C.ID)<=?))
                ORDER BY C.ID FETCH FIRST 1 ROWS ONLY
                """,this::work,id,Timestamp.from(Instant.now().minusSeconds(settings.retrySeconds())));
            if(rows.isEmpty())return null;
            Work w=rows.getFirst();
            if(db.update("UPDATE MIG_CONTENT SET STATUS='IN_PROGRESS' WHERE ID=? AND STATUS IN ('PENDING','RETRY_PENDING')",w.id())!=1)return null;
            db.update("INSERT INTO MIG_ATTEMPT(MIG_CONTENT_ID,ATTEMPT_NO,STARTED_AT) VALUES(?,?,?)",w.id(),w.attempt(),now());
            return w;
        });
    }
    @Scheduled(fixedDelay=1000)
    public synchronized void tick(){
        if(closing||(!gateway.demo()&&!settings.live()))return;
        var jobs=db.queryForList("SELECT ID FROM MIG_JOB WHERE STATUS='RUNNING' ORDER BY CREATED_AT FETCH FIRST 2 ROWS ONLY",String.class);
        if(jobs.size()!=1)return;
        String id=jobs.getFirst();
        if(consecutiveTransient>=3){
            tx.executeWithoutResult(s->{status(id,"PAUSED");event(id,"CIRCUIT_PAUSED","Three consecutive transient failures; investigate connectivity");});return;
        }
        while(settings.windowOpen() && active<dispatchLimit){
            Work w=claim(id);if(w==null)break;
            submit(()->run(w,false));
        }
        if(active==0 && count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS IN ('PENDING','RETRY_PENDING','IN_PROGRESS','VERIFYING')",id)==0){
            long errors=count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS IN ('FAILED','VALIDATION_FAILED','RECONCILE_REQUIRED')",id);
            tx.executeWithoutResult(s->{status(id,errors==0?"COMPLETED":"COMPLETED_WITH_ERRORS");event(id,"JOB_FINISHED",errors+" unresolved revision entries");});
        }
    }
    private synchronized void submit(Runnable task){
        active++;
        try{pool.submit(()->{String name=Thread.currentThread().getName();long started=System.nanoTime();workerStarted(name);try{task.run();}catch(RuntimeException e){LOG.error("Migration task aborted: {}",e.getClass().getSimpleName());}finally{workerEnded(name,started);settledTasks.increment();synchronized(this){active--;}}});}
        catch(RejectedExecutionException e){active--;throw e;}
    }
    private void finish(Work w,String state,Integer http,String code,String detail){
        tx.executeWithoutResult(s->{
            db.update("UPDATE MIG_ATTEMPT SET ENDED_AT=?,HTTP_STATUS=?,ERROR_CODE=?,ERROR_MESSAGE=? WHERE MIG_CONTENT_ID=? AND ATTEMPT_NO=?",
                now(),http,code,detail,w.id(),w.attempt());
            db.update("UPDATE MIG_CONTENT SET STATUS=?,VERIFIED_AT=? WHERE ID=?",state,"SUCCESS".equals(state)?now():null,w.id());
        });
    }
    private synchronized void transientResult(boolean failure){if(failure){consecutiveTransient++;if(consecutiveTransient>=2)dispatchLimit=Math.max(1,dispatchLimit/2);}else consecutiveTransient=0;}
    private String sourceHash(Work w){
        return db.query("SELECT SOURCE_SHA256 FROM MIG_INTEGRITY WHERE MIG_CONTENT_ID=?",(r,n)->r.getString(1),w.id())
            .stream().findFirst().orElse(null);
    }
    private void saveSource(Work w,WccGateway.Digest digest){
        String previous=sourceHash(w);
        if(previous!=null){
            if(!previous.equals(digest.sha256()))throw new WccFailure(null,"SOURCE_CHECKSUM_CHANGED","Source primary changed since prior attempt; no write issued",false);
            return;
        }
        db.update("INSERT INTO MIG_INTEGRITY(MIG_CONTENT_ID,SOURCE_SHA256,SOURCE_BYTES,SOURCE_READ_AT) VALUES(?,?,?,?)",
            w.id(),digest.sha256(),digest.bytes(),now());
    }
    private Map<String,WccGateway.Digest> savedAdditional(Work w){
        Map<String,WccGateway.Digest> values=new TreeMap<>();
        db.query("SELECT RENDITION_KEY,SOURCE_SHA256,SOURCE_BYTES FROM MIG_RENDITION_DIGEST WHERE MIG_CONTENT_ID=?",r->{
            values.put(r.getString(1),new WccGateway.Digest(r.getString(2),r.getLong(3)));
        },w.id());
        return values;
    }
    private boolean hasAdditionalBaseline(Work w){
        return count("SELECT COUNT(*) FROM MIG_RENDITION_BASELINE WHERE MIG_CONTENT_ID=?",w.id())==1;
    }
    private void saveAdditional(Work w){
        var values=gateway.additionalDigests(w.revision(),settings.maxChecksumBytes());
        tx.executeWithoutResult(s->{
            if(hasAdditionalBaseline(w)){
                if(!savedAdditional(w).equals(values))throw new WccFailure(null,"RENDITION_BASELINE_CHANGED","Additional rendition inventory or checksum changed; no write issued",false);
                return;
            }
            db.update("INSERT INTO MIG_RENDITION_BASELINE(MIG_CONTENT_ID,CAPTURED_AT) VALUES(?,?)",w.id(),now());
            values.forEach((key,d)->db.update("INSERT INTO MIG_RENDITION_DIGEST(MIG_CONTENT_ID,RENDITION_KEY,SOURCE_SHA256,SOURCE_BYTES) VALUES(?,?,?,?)",w.id(),key,d.sha256(),d.bytes()));
        });
    }
    private boolean verifyAdditional(Work w){
        if(!hasAdditionalBaseline(w))return false;
        var expected=savedAdditional(w);
        var current=gateway.additionalDigests(w.revision(),settings.maxChecksumBytes());
        tx.executeWithoutResult(s->{
            db.update("UPDATE MIG_RENDITION_DIGEST SET DEST_SHA256=NULL,DEST_BYTES=NULL,VERIFIED_AT=NULL WHERE MIG_CONTENT_ID=?",w.id());
            current.forEach((key,d)->db.update("UPDATE MIG_RENDITION_DIGEST SET DEST_SHA256=?,DEST_BYTES=?,VERIFIED_AT=? WHERE MIG_CONTENT_ID=? AND RENDITION_KEY=?",
                d.sha256(),d.bytes(),now(),w.id(),key));
        });
        return expected.equals(current);
    }
    private boolean verifyDigest(Work w){
        String expected=sourceHash(w);
        if(expected==null)return false; // Existing target without a pre-write baseline cannot become SUCCESS.
        var actual=gateway.primaryDigest(w.revision(),settings.maxChecksumBytes());
        db.update("UPDATE MIG_INTEGRITY SET DEST_SHA256=?,DEST_BYTES=?,DEST_READ_AT=? WHERE MIG_CONTENT_ID=?",
            actual.sha256(),actual.bytes(),now(),w.id());
        return expected.equals(actual.sha256())&&actual.bytes()==w.revision().bytes()&&verifyAdditional(w);
    }
    private void run(Work w,boolean reconcile){
        boolean mayHaveWritten=reconcile;Integer http=null;
        try{
            var before=gateway.inspect(w.revision(),w.target());
            if(w.target().equals(before.rule())){
                boolean verified=before.primaryVerified()&&(!reconcile||verifyDigest(w));
                String state=verified?(reconcile?"SUCCESS":"SKIPPED"):"VALIDATION_FAILED";
                finish(w,state,null,verified?null:"VERIFY_INCOMPLETE",verified?null:"Target metadata or saved primary checksum did not verify");
                transientResult(false);return;
            }
            if(reconcile){
                finish(w,"RECONCILE_REQUIRED",null,"OUTCOME_UNKNOWN","Target not verified; manual investigation required before any new write");return;
            }
            if(!w.revision().rule().equals(before.rule())){
                finish(w,"FAILED",null,"SOURCE_CHANGED","Current storage rule differs from discovery; no write issued");return;
            }
            if(!settings.allowed(w.revision().rule(),w.target()))throw new WccFailure(null,"RULE_NOT_ALLOWED","Storage rules no longer allowlisted",false);
            if(!gateway.demo()&&!settings.live())throw new WccFailure(null,"WRITE_DISABLED","Live write is disabled",false);
            saveSource(w,gateway.primaryDigest(w.revision(),settings.maxChecksumBytes()));
            saveAdditional(w);
            // Do not send a new write after the window closes during the source read.
            if(!settings.windowOpen()){
                finish(w,"PENDING",null,"WINDOW_CLOSED","Write deferred until the configured window opens");
                return;
            }
            // Recheck source state after streaming the baseline.
            var latest=gateway.inspect(w.revision(),w.target());
            if(!w.revision().rule().equals(latest.rule())){
                finish(w,"FAILED",null,"SOURCE_CHANGED","Source rule changed during baseline read; no write issued");return;
            }
            if(!settings.windowOpen()){
                finish(w,"PENDING",null,"WINDOW_CLOSED","Write deferred until the configured window opens");return;
            }
            mayHaveWritten=true; // Persisted IN_PROGRESS before sending the request.
            http=gateway.migrate(w.revision(),w.target());
            db.update("UPDATE MIG_CONTENT SET STATUS='VERIFYING' WHERE ID=?",w.id());
            var after=gateway.inspect(w.revision(),w.target());
            if(w.target().equals(after.rule())&&after.primaryVerified()&&verifyDigest(w))
                finish(w,"SUCCESS",http,null,null);
            else finish(w,"VALIDATION_FAILED",http,"VERIFY_INCOMPLETE","Target rule, primary metadata or primary/additional rendition checksum did not verify");
            transientResult(false);
        }catch(RuntimeException ex){
            WccFailure f=ex instanceof WccFailure wf?wf:null;
            boolean temporary=f!=null&&f.transientError;
            String state=mayHaveWritten?"RECONCILE_REQUIRED":temporary&&w.attempt()<3?"RETRY_PENDING":"FAILED";
            finish(w,state,f!=null&&f.httpStatus!=null?f.httpStatus:http,f==null?"INTERNAL":f.code,safe(ex));
            transientResult(temporary);
        }
    }
    public synchronized void reconcile(String jobId,long itemId){
        idle();JobRow j=job(jobId);noOther(jobId);
        if(Set.of("RUNNING","DISCOVERING").contains(j.status()))throw conflict("Pause running work before reconciliation");
        var w=tx.execute(s->{
            var rows=db.query(WORK_SQL+" WHERE C.ID=? AND C.JOB_ID=? AND C.STATUS IN ('RECONCILE_REQUIRED','VALIDATION_FAILED')",this::work,itemId,jobId);
            if(rows.isEmpty())throw conflict("Item is not awaiting reconciliation");
            Work item=rows.getFirst();
            db.update("UPDATE MIG_CONTENT SET STATUS='VERIFYING' WHERE ID=?",item.id());
            db.update("INSERT INTO MIG_ATTEMPT(MIG_CONTENT_ID,ATTEMPT_NO,STARTED_AT) VALUES(?,?,?)",item.id(),item.attempt(),now());
            event(jobId,"RECONCILE","Read-only reconciliation of revision entry "+itemId);return item;
        });
        submit(()->{run(w,true);
            if("COMPLETED_WITH_ERRORS".equals(job(jobId).status()) && count("SELECT COUNT(*) FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS IN ('FAILED','VALIDATION_FAILED','RECONCILE_REQUIRED','PENDING','RETRY_PENDING','IN_PROGRESS','VERIFYING')",jobId)==0)
                tx.executeWithoutResult(s->{status(jobId,"COMPLETED");event(jobId,"RECONCILED","All unresolved items verified");});
        });
    }
}
