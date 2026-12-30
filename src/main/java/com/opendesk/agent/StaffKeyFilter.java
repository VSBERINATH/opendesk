package com.opendesk.agent;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Locks the staff-only endpoints: tickets, call notes (audit) and the MCP server.
 * They show customer conversations, so a request must carry the header
 *   X-Staff-Key: <opendesk.staff-api-key>
 * Fails closed: if no key is configured, nobody gets in.
 * In production this would be real staff login (OAuth / SSO); an API key is the simple first step.
 */
@Component
public class StaffKeyFilter implements Filter {

    private static final Logger log = LoggerFactory.getLogger(StaffKeyFilter.class);
    static final String HEADER = "X-Staff-Key";

    private final byte[] key;

    public StaffKeyFilter(@Value("${opendesk.staff-api-key:}") String key) {
        this.key = key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
        if (key == null || key.isBlank()) {
            log.warn("opendesk.staff-api-key is empty: staff endpoints are closed to everyone");
        } else if ("demo-staff-key".equals(key)) {
            log.warn("Using the demo staff key. Set OPENDESK_STAFF_KEY before showing this to anyone else.");
        }
    }

    static boolean isStaffPath(String path) {
        return path.startsWith("/api/tickets") || path.startsWith("/api/audit") || path.startsWith("/api/demo")
            || path.equals("/sse") || path.startsWith("/mcp");
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest http = (HttpServletRequest) req;
        if (isStaffPath(http.getRequestURI()) && !validKey(http.getHeader(HEADER))) {
            ((HttpServletResponse) res).sendError(HttpServletResponse.SC_UNAUTHORIZED, "Staff key required");
            return;
        }
        chain.doFilter(req, res);
    }

    private boolean validKey(String given) {
        if (key.length == 0 || given == null) return false;
        // constant-time compare, so timing does not leak how much of the key was right
        return MessageDigest.isEqual(key, given.getBytes(StandardCharsets.UTF_8));
    }
}
