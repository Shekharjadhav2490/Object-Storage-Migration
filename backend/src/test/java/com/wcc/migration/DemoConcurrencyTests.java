package com.wcc.migration;
import com.wcc.migration.wcc.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DemoConcurrencyTests {
 @Test void concurrentGatewayStateIsolation()throws Exception{
  for(int workers:new int[]{1,4,8,16,32,64}){
   var gateway=new DemoGateway();
   var revisions=new ArrayList<WccGateway.Revision>();
   var start=LocalDate.of(2000,1,1);
   gateway.discover(start,start.plusDays(33333), "FS",r->{if(revisions.size()<100_000)revisions.add(r);});
   assertEquals(100_000,revisions.size());
   var seen=ConcurrentHashMap.<Long>newKeySet();
   try(var pool=Executors.newFixedThreadPool(workers)){
    var tasks=new ArrayList<Callable<Void>>();
    for(var r:revisions)tasks.add(()->{
     assertTrue(seen.add(r.did()));
     try{gateway.inspect(r,"OCI");}catch(WccFailure ex){gateway.inspect(r,"OCI");}
     assertEquals(204,gateway.migrate(r,"OCI"));
     assertTrue(gateway.inspect(r,"OCI").primaryVerified());
     return null;
    });
    for(var future:pool.invokeAll(tasks,60,TimeUnit.SECONDS))future.get();
   }
   assertEquals(revisions.size(),seen.size());
  }
 }
}
