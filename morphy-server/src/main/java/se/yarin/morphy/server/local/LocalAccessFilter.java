package se.yarin.morphy.server.local;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Guards a server running on the user's machine:
 *
 * <ul>
 *   <li>The Host header must name the server itself (127.0.0.1, localhost or [::1], on its port).
 *       A web page can't then reach it through a domain of its own that resolves to 127.0.0.1 (DNS
 *       rebinding).
 *   <li>Every request but the health check, the pairing page and CORS preflights must carry the
 *       access token ({@link
 *       LocalAccess}): as a bearer token, as the cookie this filter sets, or once as the {@code
 *       token} parameter of a page's URL. The page is then redirected to itself without it, with
 *       the cookie set, so the token doesn't stay in the address bar and the page's own requests
 *       carry it from then on.
 * </ul>
 */
@Component
@ConditionalOnProperty("app.local.enabled")
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class LocalAccessFilter extends OncePerRequestFilter {
  private static final Logger log = LoggerFactory.getLogger(LocalAccessFilter.class);

  static final String TOKEN_PARAMETER = "token";
  static final String HEALTH_PATH = "/api/health";
  // Pairing a site's web app with the server, where the user decides (PairingController)
  static final String PAIR_PATH = "/pair";

  private final LocalAccess access;

  public LocalAccessFilter(LocalAccess access) {
    this.access = access;
  }

  /**
   * The name of the cookie with the token. Cookies don't keep ports apart, so the port is in its
   * name: two servers on the same machine (the desktop app and the companion) each get their own.
   */
  static @NotNull String cookieName(int port) {
    return "morphy_token_" + port;
  }

  @Override
  protected void doFilterInternal(
      @NotNull HttpServletRequest request,
      @NotNull HttpServletResponse response,
      @NotNull FilterChain chain)
      throws ServletException, IOException {
    int port = request.getLocalPort();
    String host = request.getHeader(HttpHeaders.HOST);
    if (!allowedHosts(port).contains(host)) {
      log.warn("Refused a request for the host {}", host);
      response.sendError(HttpServletResponse.SC_FORBIDDEN, "Unknown host");
      return;
    }
    if ("OPTIONS".equals(request.getMethod())
        || HEALTH_PATH.equals(request.getRequestURI())
        || PAIR_PATH.equals(request.getRequestURI())) {
      chain.doFilter(request, response);
      return;
    }

    String parameterToken = request.getParameter(TOKEN_PARAMETER);
    if ("GET".equals(request.getMethod())
        && !request.getRequestURI().startsWith("/api/")
        && access.matches(parameterToken)) {
      ResponseCookie cookie =
          ResponseCookie.from(cookieName(port), access.token())
              .httpOnly(true)
              .sameSite("Strict")
              .path("/")
              .maxAge(Duration.ofDays(365))
              .build();
      response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
      response.sendRedirect(withoutToken(request));
      return;
    }

    if (access.matches(bearerToken(request)) || access.matches(cookieToken(request, port))) {
      chain.doFilter(request, response);
      return;
    }

    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    if (request.getRequestURI().startsWith("/api/")) {
      response.setContentType("application/json");
      response.getWriter().write("{\"error\": \"Missing or wrong access token\"}");
    } else {
      response.setContentType("text/plain;charset=UTF-8");
      response
          .getWriter()
          .write(
              "Morphy needs its access token. Open it from the Morphy app, or from the link the"
                  + " server logged when it started.\n");
    }
  }

  static Set<String> allowedHosts(int port) {
    return Stream.of("127.0.0.1", "localhost", "[::1]")
        .map(host -> host + ":" + port)
        .collect(Collectors.toSet());
  }

  private static @Nullable String bearerToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    return header != null && header.startsWith("Bearer ") ? header.substring(7).trim() : null;
  }

  private static @Nullable String cookieToken(HttpServletRequest request, int port) {
    if (request.getCookies() == null) return null;
    for (Cookie cookie : request.getCookies()) {
      if (cookie.getName().equals(cookieName(port))) return cookie.getValue();
    }
    return null;
  }

  /** The request's path and query, without the token parameter. */
  private static String withoutToken(HttpServletRequest request) {
    String query =
        request.getParameterMap().entrySet().stream()
            .filter(entry -> !entry.getKey().equals(TOKEN_PARAMETER))
            .flatMap(
                entry ->
                    Stream.of(entry.getValue())
                        .map(
                            value ->
                                URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                                    + "="
                                    + URLEncoder.encode(value, StandardCharsets.UTF_8)))
            .collect(Collectors.joining("&"));
    return request.getRequestURI() + (query.isEmpty() ? "" : "?" + query);
  }
}
