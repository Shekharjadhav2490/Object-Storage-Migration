package com.wcc.migration.api;

import com.wcc.migration.wcc.MigrationSettings;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;
import java.util.Properties;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/database")
public class DatabaseSetupController {
    private final MigrationSettings settings;
    private final Environment env;
    public DatabaseSetupController(MigrationSettings settings,Environment env){this.settings=settings;this.env=env;}
    public record Candidate(String type,String url,String username,String password){}
    @PostMapping("/test")
    public Map<String,Object> test(@RequestBody Candidate candidate,HttpServletRequest request){
        if(!"ADMIN".equals(request.getAttribute("mig.role")))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String url; Properties props=new Properties();
        if("H2".equals(candidate.type())&&!settings.real()){
            url="jdbc:h2:mem:setup_probe;MODE=Oracle";props.setProperty("user","sa");props.setProperty("password","");
        }else if("ORACLE".equals(candidate.type())){
            String approved=env.getProperty("mig.setup-approved-db-url","");
            if(approved.isBlank()||!approved.equals(candidate.url())||!approved.startsWith("jdbc:oracle:thin:@"))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Database endpoint is not approved");
            if(!settings.real()&&!env.getProperty("mig.setup-local-oracle",Boolean.class,false))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if(candidate.username()==null||!candidate.username().matches("[A-Za-z][A-Za-z0-9_$#]{0,127}")||candidate.password()==null||candidate.password().isEmpty())
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Schema credentials required");
            url=approved;
            props.setProperty("user",candidate.username());props.setProperty("password",candidate.password());
            props.setProperty("oracle.net.CONNECT_TIMEOUT","10000");props.setProperty("oracle.jdbc.ReadTimeout","10000");
        }else throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unsupported database type");
        long start=System.nanoTime();
        try(Connection connection=DriverManager.getConnection(url,props)){
            if(!connection.isValid(5))throw new java.sql.SQLException("Connection validation failed");
            return Map.of("status","CONNECTED","product",connection.getMetaData().getDatabaseProductName(),"elapsedMillis",(System.nanoTime()-start)/1000000);
        }catch(java.sql.SQLException ex){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Database connection test failed");}
        finally{props.clear();}
    }
}
