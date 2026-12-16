package com.wcc.migration.api;

import com.wcc.migration.wcc.MigrationSettings;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.http.server.PathContainer.PathSegment;
import org.springframework.web.util.ServletRequestPathUtils;
import java.util.stream.Collectors;

@Component
public class OperatorFilter extends OncePerRequestFilter {
    private final MigrationSettings settings;
    private final JdbcTemplate db;
    public OperatorFilter(MigrationSettings settings,JdbcTemplate db){this.settings=settings;this.db=db;}
    private boolean same(String input,String configured){
        return input!=null&&!configured.isBlank()&&MessageDigest.isEqual(input.getBytes(StandardCharsets.UTF_8),configured.getBytes(StandardCharsets.UTF_8));
    }
    private void reject(HttpServletResponse response,int status,String message)throws IOException{
        response.setStatus(status);response.setContentType("application/json");response.getWriter().write("{\"message\":\""+message+"\"}");
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws ServletException,IOException {
        // Apply the same decoded, matrix-parameter-free path semantics as MVC.
        String path=ServletRequestPathUtils.parseAndCache(request).pathWithinApplication().elements().stream()
            .map(element -> element instanceof PathSegment segment ? segment.valueToMatch() : element.value())
            .collect(Collectors.joining());
        if(!path.startsWith("/api/")){chain.doFilter(request,response);return;}
        response.setHeader("Cache-Control","no-store");
        String role="ADMIN",actor="demo";
        if(settings.real()){
            String key=request.getHeader("X-Migration-Operator-Key");
            if(same(key,settings.adminKey()))role="ADMIN";
            else if(same(key,settings.operatorKey()))role="OPERATOR";
            else if(same(key,settings.viewerKey()))role="VIEWER";
            else{reject(response,401,"Access key required");return;}
            if(settings.adminWorkflow()&&(!role.equals("ADMIN")||!settings.actor("ADMIN").equals(request.getHeader("X-Migration-Admin-User")))){reject(response,403,"Administrator access required");return;}
            actor=settings.actor(role);
        }
        request.setAttribute("mig.role",role);request.setAttribute("mig.actor",actor);
        boolean read=request.getMethod().equals("GET")||request.getMethod().equals("HEAD");
        if((!read&&role.equals("VIEWER"))||(path.startsWith("/api/v1/admin/")&&!role.equals("ADMIN"))){
            reject(response,403,"Insufficient role permissions");return;
        }
        if(read){chain.doFilter(request,response);return;}
        // Persist intent before dispatch; no request bodies or credentials in audit.
        String action=(request.getMethod()+" "+path);
        if(action.length()>500){reject(response,400,"Invalid action path");return;}
        db.update("INSERT INTO MIG_OPERATOR_AUDIT(ACTOR,ACTOR_ROLE,ACTION_PATH,CREATED_AT) VALUES(?,?,?,?)",actor,role,action,Timestamp.from(Instant.now()));
        try{chain.doFilter(request,response);}
        finally{
            db.update("INSERT INTO MIG_OPERATOR_AUDIT(ACTOR,ACTOR_ROLE,ACTION_PATH,HTTP_STATUS,CREATED_AT) VALUES(?,?,?,?,?)",
              actor,role,action,response.getStatus(),Timestamp.from(Instant.now()));
        }
    }
}
