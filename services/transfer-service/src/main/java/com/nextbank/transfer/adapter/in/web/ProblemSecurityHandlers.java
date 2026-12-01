package com.nextbank.transfer.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 401 and 403 raised by the security filter chain, BEFORE any controller runs, rendered as RFC 9457 problems like
 * every other error. The 401 detail is deliberately generic: it never says why a token was rejected.
 */
@Component
class ProblemSecurityHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final Logger AUDIT = LoggerFactory.getLogger("nextbank.audit");

    private final BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    private final JsonMapper json;

    ProblemSecurityHandlers(JsonMapper json) {
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        bearer.commence(request, response, ex); // sets 401 and the WWW-Authenticate: Bearer challenge
        // who is unknown (the token was missing or invalid) and the token itself is never logged
        AUDIT.warn("audit outcome=DENIED action=http.authenticate method={} path={}", request.getMethod(), printable(request.getRequestURI()));
        write(response, 401, "unauthenticated", "Authentication required",
                "A valid bearer access token is required.");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        AUDIT.warn("audit outcome=DENIED action=http.authorize subject={} method={} path={}",
                who == null ? "unknown" : who.getName(), request.getMethod(), printable(request.getRequestURI()));
        write(response, 403, "forbidden", "Forbidden", "You are not allowed to perform this operation.");
    }

    /** Request data goes into a log line: strip control characters so it cannot forge extra audit entries. */
    private static String printable(String raw) {
        String clean = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}\\s]", "_");
        return clean.length() <= 200 ? clean : clean.substring(0, 200);
    }

    private void write(HttpServletResponse response, int status, String slug, String title, String detail)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "urn:nextbank:problem:" + slug);
        body.put("title", title);
        body.put("status", status);
        body.put("detail", detail);
        body.put("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY));
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(json.writeValueAsString(body));
    }
}
