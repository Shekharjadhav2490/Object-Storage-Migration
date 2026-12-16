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
    // Reserved internal value for manifests awaiting a destination; never a writable rule.
    public static final String UNSELECTED_TARGET="__MIG_TIER_PENDING__";
    private final Environment env;
    public MigrationSettings(Environment env){this.env=env;}
    public String environment(){String name=env.getProperty("mig.environment","DEV");if(!Set.of("DEV","TEST","UAT","PROD").contains(name))throw new IllegalArgumentException("Invalid MIG_ENVIRONMENT");return name;}
    public boolean adminWorkflow(){return env.getProperty("mig.admin-workflow",Boolean.class,false);}
    public String coordinatorPath(){return env.getProperty("mig.coordinator-path","");}
    public String endpointIdentity(){return real()?env.getProperty("mig.wcc-url",""):"demo";}
    public String mode(){return env.getProperty("mig.mode","demo");}
    public boolean real(){return "wcc".equals(mode());}
    public boolean live(){return real()&&env.getProperty("mig.live-write",Boolean.class,false)&&(!environment().equals("PROD")||env.getProperty("mig.prod-approved",Boolean.class,false));}
    public int maxRevisions(){return Math.clamp(env.getProperty("mig.max-revisions",Integer.class,1000),1,10000);}
    public int workers(){return Math.clamp(env.getProperty("mig.workers",Integer.class,1),1,64);}
    public int requestsPerSecond(){return Math.clamp(env.getProperty("mig.requests-per-second",Integer.class,10),1,100); }
    public int retrySeconds(){return Math.clamp(env.getProperty("mig.retry-seconds",Integer.class,30),1,3600);}
    public long maxChecksumBytes(){return Math.clamp(env.getProperty("mig.max-checksum-bytes",Long.class,100_000_000L),1L,2_000_000_000L);}
    public String windowStart(){return env.getProperty("mig.window-start-utc","");}
    public String windowEnd(){return env.getProperty("mig.window-end-utc","");}
    public boolean windowOpen(){return windowOpenAt(java.time.LocalTime.now(java.time.ZoneOffset.UTC));}
    public boolean windowOpenAt(java.time.LocalTime time){
        if(windowStart().isBlank()&&windowEnd().isBlank())return true;
        var start=java.time.LocalTime.parse(windowStart());var end=java.time.LocalTime.parse(windowEnd());
        if(start.equals(end))throw new IllegalArgumentException("Migration window start and end must differ");
        return start.isBefore(end)?!time.isBefore(start)&&time.isBefore(end):!time.isBefore(start)||time.isBefore(end);
    }
    public String viewerKey(){return env.getProperty("mig.viewer-key","");}
    public String adminKey(){return env.getProperty("mig.admin-key","");}
    public String actor(String role){return env.getProperty("mig."+role.toLowerCase(java.util.Locale.ROOT)+"-name",role.toLowerCase(java.util.Locale.ROOT));}
    public boolean notifications(){return real()&&env.getProperty("mig.notifications-enabled",Boolean.class,false);}
    public Set<String> expectedCore(){
        String raw=env.getProperty("mig.expected-core-renditions","");
        if(raw.equalsIgnoreCase("none"))return Set.of();
        Set<String> configured=set("mig.expected-core-renditions");
        if(!Set.of("web","alternate").containsAll(configured)||configured.isEmpty()&&live())
            throw new IllegalArgumentException("Explicit MIG_EXPECTED_CORE_RENDITIONS=none, web, alternate, or web,alternate required for live pilot");
        return configured;
    }
    public String operatorKey(){return env.getProperty("mig.operator-key","");}
    private Set<String> set(String key){
        return Arrays.stream(env.getProperty(key,"").split(",")).map(String::strip).filter(s->!s.isBlank()).collect(Collectors.toUnmodifiableSet());
    }
    public java.util.Map<String,String> tierRules(){
        if(!real())return java.util.Map.of("Standard","DemoOCIStandard",
            "InfrequentAccess","DemoOCIInfrequentAccess","Archive","DemoOCIArchive");
        var result=new java.util.LinkedHashMap<String,String>();
        for(String tier:java.util.List.of("Standard","InfrequentAccess")){
            String rule=env.getProperty("mig.tier."+tier.toLowerCase(java.util.Locale.ROOT),"").strip();
            if(!rule.isEmpty()&&!UNSELECTED_TARGET.equalsIgnoreCase(rule)&&set("mig.target-rules").contains(rule))result.put(tier,rule);
        }
        if(result.size()!=new java.util.HashSet<>(result.values()).size())throw new IllegalArgumentException("Tier rules must be distinct");
        return java.util.Map.copyOf(result);
    }
    public boolean sourceAllowed(String source){
        return !source.isBlank()&&!UNSELECTED_TARGET.equalsIgnoreCase(source)&&(!real()||set("mig.source-rules").contains(source));
    }
    public boolean allowed(String source,String target){
        return sourceAllowed(source)&&!target.isBlank()&&!UNSELECTED_TARGET.equalsIgnoreCase(target)
            &&(!real()||set("mig.target-rules").contains(target));
    }
    @Bean public WccGateway gateway(ObjectMapper json){
        windowOpen(); // Validate both times at startup, even in demo mode.
        if(!real()){
            if(!"demo".equals(mode()))throw new IllegalArgumentException("MIG_MODE must be demo or wcc");
            return new DemoGateway();
        }
        if(!Arrays.asList(env.getActiveProfiles()).contains("oracle") || operatorKey().length()<24 ||
            set("mig.source-rules").isEmpty() || set("mig.target-rules").isEmpty() ||
            !env.getProperty("server.address","").equals("127.0.0.1"))
            throw new IllegalArgumentException("WCC mode requires dedicated Oracle schema, loopback binding, allowlisted rules and a 24+ character operator key");
        if(adminWorkflow()&&(adminKey().length()<24||coordinatorPath().isBlank()))throw new IllegalArgumentException("Admin workflow requires admin key and shared coordinator path");
        var keys=java.util.List.of(operatorKey(),viewerKey(),adminKey()).stream().filter(k->!k.isBlank()).toList();
        if(keys.stream().anyMatch(k->k.length()<24)||new java.util.HashSet<>(keys).size()!=keys.size())
            throw new IllegalArgumentException("Configured role keys must be distinct and at least 24 characters");
        for(String role:java.util.List.of("ADMIN","OPERATOR","VIEWER")){
            if(!actor(role).matches("[A-Za-z0-9_.@-]{1,100}"))throw new IllegalArgumentException("Invalid local actor label");
        }
        return new OracleWccGateway(env.getProperty("mig.wcc-url",""),env.getProperty("mig.wcc-token",""),
            env.getProperty("mig.wcc-user",""),env.getProperty("mig.wcc-password",""),env.getProperty("mig.search-template",""),
            set("mig.buckets"),Math.clamp(env.getProperty("mig.max-pages",Integer.class,200),1,10000),json,expectedCore(),requestsPerSecond(),tierRules());
    }
}
