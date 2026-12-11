package com.wcc.migration.api;

import com.wcc.migration.wcc.MigrationSettings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class OperatorFilter extends OncePerRequestFilter {
    private final MigrationSettings settings;
    public OperatorFilter(MigrationSettings settings){this.settings=settings;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws ServletException,IOException {
        if(settings.real() && request.getRequestURI().startsWith("/api/")){
            String key=request.getHeader("X-Migration-Operator-Key");
            if(key==null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),settings.operatorKey().getBytes(StandardCharsets.UTF_8))){
                response.setStatus(401);response.setContentType("application/json");response.getWriter().write("{\"message\":\"Operator key required\"}");return;
            }
        }
        chain.doFilter(request,response);
    }
}
