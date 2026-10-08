package se.yarin.morphy.server.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jetbrains.annotations.NotNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Makes the pages the server serves cross-origin isolated, as the web app's multi-threaded chess
 * engine needs (SharedArrayBuffer): the same headers its development server sends (see
 * vite.config.ts), on every response, as the engine's worker needs them too.
 */
@Component
public class CrossOriginIsolationFilter extends OncePerRequestFilter {
  @Override
  protected void doFilterInternal(
      @NotNull HttpServletRequest request,
      @NotNull HttpServletResponse response,
      @NotNull FilterChain chain)
      throws ServletException, IOException {
    response.setHeader("Cross-Origin-Opener-Policy", "same-origin");
    response.setHeader("Cross-Origin-Embedder-Policy", "require-corp");
    chain.doFilter(request, response);
  }
}
