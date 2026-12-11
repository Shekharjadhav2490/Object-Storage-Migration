package com.wcc.migration.wcc;

import java.time.LocalDate;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public class DemoGateway implements WccGateway {
    private final ConcurrentHashMap<Long,String> rules=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long,Boolean> failedOnce=new ConcurrentHashMap<>();
    @Override public boolean demo(){return true;}
    @Override public void discover(LocalDate from, LocalDate to, String source, Consumer<Revision> consumer) {
        for(LocalDate day=from; !day.isAfter(to);day=day.plusDays(1)) {
            long base=(day.toEpochDay()+100000)*10;
            for(int i=1;i<=3;i++){
                long did=base+i;
                rules.putIfAbsent(did,source);
                consumer.accept(new Revision(did,"DEMO-"+base,""+i,day,source,1000000L*i));
            }
        }
    }
    @Override public Inspection inspect(Revision r,String target) {
        String rule=rules.getOrDefault(r.did(),r.rule());
        if(r.did()%10==2 && failedOnce.putIfAbsent(r.did(),true)==null)
            throw new WccFailure(503,"DEMO_TRANSIENT","Simulated temporary read failure",true);
        return new Inspection(r.did(),r.contentId(),rule,target.equals(rule));
    }
    @Override public int migrate(Revision r,String target){
        rules.put(r.did(),target);
        return 204;
    }
}
