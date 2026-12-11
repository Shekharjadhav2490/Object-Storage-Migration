package com.wcc.migration.api;

import com.wcc.migration.wcc.MigrationSettings;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OperatorFilterTests {
    private static final String VIEWER = "viewer-key-for-filter-test";
    private final OperatorFilter filter = new OperatorFilter(new MigrationSettings(new MockEnvironment()
        .withProperty("mig.mode","wcc").withProperty("mig.viewer-key",VIEWER)), new JdbcTemplate());

    @Test void apiProtectionUsesDecodedPathsAndContextRoot() throws Exception {
        assertEquals(401, status("GET","/utility/api;foo=bar/v1/portfolio/history",null));
        assertEquals(403, status("GET","/utility/api/v1/%61dmin/audit",VIEWER));
        assertEquals(403, status("POST","/utility/api/v1/jobs",VIEWER));
        assertEquals(200, status("GET","/utility/api/v1/portfolio/history",VIEWER));
    }

    private int status(String method,String uri,String key) throws Exception {
        var request = new MockHttpServletRequest(method,uri);
        request.setContextPath("/utility");
        if (key != null) request.addHeader("X-Migration-Operator-Key",key);
        var response = new MockHttpServletResponse();
        filter.doFilter(request,response,new MockFilterChain());
        return response.getStatus();
    }
}
