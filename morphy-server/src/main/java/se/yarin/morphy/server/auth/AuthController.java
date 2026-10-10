package se.yarin.morphy.server.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Who is signed in to the public server, signing out, and handing a token to a client on another
 * site: the desktop app or the companion's web app, which can't use the server's cookie.
 */
@RestController
@ConditionalOnProperty("app.auth.enabled")
public class AuthController {
  /** The fragment parameters a client gets its token in */
  public static final String TOKEN_PARAMETER = "morphy-token";

  public static final String SERVER_PARAMETER = "morphy-server";

  private final AuthTokens tokens;
  private final AllowedEmails allowed;
  private final List<String> returnOrigins;

  public AuthController(
      AuthTokens tokens,
      AllowedEmails allowed,
      @Value("${app.auth.token-return-origins:}") List<String> returnOrigins) {
    this.tokens = tokens;
    this.allowed = allowed;
    this.returnOrigins = returnOrigins.stream().filter(o -> !o.isBlank()).toList();
  }

  /** The user signed in, or 401. */
  @GetMapping("/api/auth/me")
  public ResponseEntity<Map<String, Object>> me(Authentication authentication) {
    if (authentication == null || !(authentication.getPrincipal() instanceof AuthTokens.User user)) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Not signed in"));
    }
    return ResponseEntity.ok(
        Map.of(
            "email", user.email(),
            "name", user.name() != null ? user.name() : user.email(),
            "admin", allowed.isAdmin(user.email())));
  }

  /** Signs out of the web app on the server's site: forgets the cookie. */
  @PostMapping("/api/auth/logout")
  public ResponseEntity<Void> logout(HttpServletRequest request) {
    ResponseCookie cookie = authCookie(request, "", 0);
    return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
  }

  /**
   * Hands a token to a client on another site: signed in (through Google, if need be), the
   * browser goes back to the client's page with the token in the URL's fragment, which isn't sent
   * to any server, along with this server's address. Only pages on the user's machine (the
   * desktop app, the companion) and the sites in {@code app.auth.token-return-origins} get one.
   */
  @GetMapping("/auth/token")
  public void token(
      @RequestParam("return") String returnTo,
      Authentication authentication,
      HttpServletRequest request,
      HttpServletResponse response)
      throws Exception {
    URI target = URI.create(returnTo);
    if (!isAllowedReturn(target) || target.getRawFragment() != null) {
      response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Tokens aren't handed to " + returnTo);
      return;
    }
    AuthTokens.User user = (AuthTokens.User) authentication.getPrincipal();
    String server = ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
    response.sendRedirect(
        returnTo
            + "#"
            + TOKEN_PARAMETER
            + "="
            + tokens.issue(user)
            + "&"
            + SERVER_PARAMETER
            + "="
            + URLEncoder.encode(server, StandardCharsets.UTF_8));
  }

  boolean isAllowedReturn(URI target) {
    if (target.getScheme() == null || target.getHost() == null) return false;
    String origin =
        target.getScheme() + "://" + target.getHost() + (target.getPort() >= 0 ? ":" + target.getPort() : "");
    boolean loopback =
        "http".equals(target.getScheme())
            && List.of("127.0.0.1", "localhost", "[::1]").contains(target.getHost());
    return loopback || returnOrigins.contains(origin);
  }

  /** The cookie the web app on the server's site has its token in. */
  static ResponseCookie authCookie(HttpServletRequest request, String token, long maxAgeSeconds) {
    return ResponseCookie.from(AuthTokenFilter.COOKIE, token)
        .httpOnly(true)
        .secure(request.isSecure())
        .sameSite("Lax")
        .path("/")
        .maxAge(maxAgeSeconds)
        .build();
  }
}
