package com.devmind.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class LocalRequestFilter extends OncePerRequestFilter {
  private final Set<String> origins;
  private final int limit;
  private long minute;
  private int calls;

  LocalRequestFilter(
      @Value(
              "${ALLOWED_ORIGINS:http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:8080,http://127.0.0.1:8080}")
          String allowed,
      @Value("${REQUESTS_PER_MINUTE:600}") int limit) {
    origins = Set.copyOf(Arrays.asList(allowed.split(",")));
    this.limit = limit;
  }

  private synchronized boolean allowCall() {
    long now = System.currentTimeMillis() / 60000;
    if (now != minute) {
      minute = now;
      calls = 0;
    }
    return ++calls <= limit;
  }

  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws IOException, ServletException {
    String id = UUID.randomUUID().toString();
    res.setHeader("X-Request-Id", id);
    String origin = req.getHeader("Origin");
    if (origin != null) {
      if (!origins.contains(origin)) {
        reject(res, 403, "Origin is not permitted.");
        return;
      }
      res.setHeader("Access-Control-Allow-Origin", origin);
      res.addHeader("Vary", "Origin");
      res.setHeader("Access-Control-Allow-Methods", "GET,POST,PATCH,DELETE,OPTIONS");
      res.setHeader("Access-Control-Allow-Headers", "Content-Type");
      if (req.getMethod().equals("OPTIONS")) {
        res.setStatus(204);
        return;
      }
    }
    if (req.getRequestURI().startsWith("/api/") && !allowCall()) {
      res.setHeader("Retry-After", "60");
      reject(res, 429, "Local request limit reached.");
      return;
    }
    try (var ignored = MDC.putCloseable("requestId", id)) {
      chain.doFilter(req, res);
    }
  }

  private void reject(HttpServletResponse res, int status, String detail) throws IOException {
    res.setStatus(status);
    res.setContentType("application/problem+json");
    res.getWriter().write("{\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
  }
}
