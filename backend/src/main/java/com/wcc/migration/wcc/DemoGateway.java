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
                if(source.equals(rules.get(did)))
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
    @Override public Digest primaryDigest(Revision r,long maxBytes){
        if(r.bytes()>maxBytes)throw new WccFailure(null,"CHECKSUM_SIZE_LIMIT","Primary exceeds pilot checksum size limit",false);
        try{
            var md=java.security.MessageDigest.getInstance("SHA-256");
            byte[] block=new byte[8192];java.util.Arrays.fill(block,(byte)(r.did()%127));
            long remaining=r.bytes();
            while(remaining>0){int n=(int)Math.min(remaining,block.length);md.update(block,0,n);remaining-=n;}
            return new Digest(java.util.HexFormat.of().formatHex(md.digest()),r.bytes());
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    @Override public java.util.Map<String,Digest> additionalDigests(Revision r,long maxBytes){
        var web=new Revision(r.did(),r.contentId(),r.revision(),r.date(),r.rule(),2000);
        var attachment=new Revision(r.did()+1,r.contentId(),r.revision(),r.date(),r.rule(),1000);
        if(maxBytes<3000)throw new WccFailure(null,"CHECKSUM_SIZE_LIMIT","Additional rendition limit exceeded",false);
        return java.util.Map.of("core:web",primaryDigest(web,maxBytes),"attachment:demo.txt",primaryDigest(attachment,maxBytes-2000));
    }
    @Override public int migrate(Revision r,String target){
        rules.put(r.did(),target);
        return 204;
    }
}
