package com.cceased.legaldocuments.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Temporary deny-all guard until real session authentication and authorization are implemented.
 * It deliberately does not expose a login route or accept any bearer token.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class FailClosedAuthenticationFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String requestId = UUID.randomUUID().toString();
        response.getWriter().write("{\"requestId\":\"" + requestId
                + "\",\"error\":{\"code\":\"UNAUTHENTICATED\","
                + "\"message\":\"Authentication required\",\"details\":{}}}");
    }
}
