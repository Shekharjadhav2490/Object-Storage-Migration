package com.wcc.migration.wcc;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
public class MigrationSettings {
    private final Environment env;
    public MigrationSettings(Environment env){this.env=env;}
    public String mode(){return env.getProperty("mig.mode","demo");}
    public boolean real(){return "wcc".equals(mode());}
    public boolean live(){return real()&&env.getProperty("mig.live-write",Boolean.class,false);}
    public int maxRevisions(){return Math.clamp(env.getProperty("mig.max-revisions",Integer.class,1000),1,10000);}
    public int workers(){return Math.clamp(env.getProperty("mig.workers",Integer.class,1),1,8);}
    public int retrySeconds(){return Math.clamp(env.getProperty("mig.retry-seconds",Integer.class,30),1,3600);}
    public String operatorKey(){return env.getProperty("mig.operator-key","");}
    private Set<String> set(String key){
        return Arrays.stream(env.getProperty(key,"").split(",")).map(String::strip).filter(s->!s.isBlank()).collect(Collectors.toUnmodifiableSet());
    }
    public boolean allowed(String source,String target){
        return !real()||(set("mig.source-rules").contains(source)&&set("mig.target-rules").contains(target));
    }
    @Bean public WccGateway gateway(ObjectMapper json){
        if(!real()){
            if(!"demo".equals(mode()))throw new IllegalArgumentException("MIG_MODE must be demo or wcc");
            return new DemoGateway();
        }
        if(!Arrays.asList(env.getActiveProfiles()).contains("oracle") || operatorKey().length()<24 ||
            set("mig.source-rules").isEmpty() || set("mig.target-rules").isEmpty() ||
            !env.getProperty("server.address","").equals("127.0.0.1"))
            throw new IllegalArgumentException("WCC mode requires dedicated Oracle schema, loopback binding, allowlisted rules and a 24+ character operator key");
        return new OracleWccGateway(env.getProperty("mig.wcc-url",""),env.getProperty("mig.wcc-token",""),
            env.getProperty("mig.wcc-user",""),env.getProperty("mig.wcc-password",""),env.getProperty("mig.search-template",""),
            set("mig.buckets"),Math.clamp(env.getProperty("mig.max-pages",Integer.class,200),1,10000),json);
    }
}
