package se.yarin.morphy.server.local;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pairing a site's web app with the server on the user's machine, so that it shows the databases
 * on the machine too. The web app sends the browser to {@code /pair}, with its origin and the page
 * to go back to; the server asks the user whether that site may use it, and if so, remembers the
 * site ({@link PairedSites}, which lets its pages call the API) and sends the browser back with the
 * access token in the URL's fragment, as the public server hands out its tokens ({@code
 * #morphy-token=…&morphy-server=…}). The page is the only one of the server that needs no token
 * ({@link LocalAccessFilter}); the user's choice is posted back with a nonce of the page, and the
 * page can't be framed, so another site can't make the choice for the user.
 */
@RestController
@ConditionalOnProperty("app.local.enabled")
public class PairingController {
  private static final Duration PAIRING_TIME = Duration.ofMinutes(10);
  private static final int MAX_PENDING = 100;

  private record Pending(String origin, String returnTo, Instant expires) {}

  private final LocalAccess access;
  private final PairedSites paired;
  private final SecureRandom random = new SecureRandom();
  private final Map<String, Pending> pending = new LinkedHashMap<>();

  public PairingController(LocalAccess access, PairedSites paired) {
    this.access = access;
    this.paired = paired;
  }

  @GetMapping("/pair")
  public void ask(
      @RequestParam("origin") String origin,
      @RequestParam("return") String returnTo,
      HttpServletResponse response)
      throws IOException {
    if (!isSiteOrigin(origin) || !returnTo.startsWith(origin + "/") || returnTo.contains("#")) {
      response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Not a page to pair with");
      return;
    }
    String nonce = newNonce();
    synchronized (pending) {
      pending.values().removeIf(p -> p.expires().isBefore(Instant.now()));
      while (pending.size() >= MAX_PENDING) pending.remove(pending.keySet().iterator().next());
      pending.put(nonce, new Pending(origin, returnTo, Instant.now().plus(PAIRING_TIME)));
    }
    response.setContentType("text/html;charset=UTF-8");
    response.setHeader("X-Frame-Options", "DENY");
    response.setHeader("Content-Security-Policy", "frame-ancestors 'none'");
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    response.getWriter().write(page(origin, nonce));
  }

  @PostMapping("/pair")
  public void answer(
      @RequestParam("nonce") String nonce,
      @RequestParam("decision") String decision,
      HttpServletRequest request,
      HttpServletResponse response)
      throws IOException {
    Pending pairing;
    synchronized (pending) {
      pairing = pending.remove(nonce);
    }
    if (pairing == null || pairing.expires().isBefore(Instant.now())) {
      response.sendError(HttpServletResponse.SC_BAD_REQUEST, "The pairing has expired; start it again");
      return;
    }
    if (!"allow".equals(decision)) {
      response.sendRedirect(pairing.returnTo());
      return;
    }
    paired.add(pairing.origin());
    String server = "http://" + request.getHeader(HttpHeaders.HOST);
    response.sendRedirect(
        pairing.returnTo()
            + "#morphy-token="
            + access.token()
            + "&morphy-server="
            + URLEncoder.encode(server, StandardCharsets.UTF_8));
  }

  /** The sites paired with the server. */
  @GetMapping("/api/paired-sites")
  public List<String> list() {
    return paired.list();
  }

  /** Unpairs a site: its pages may no longer call the server. */
  @DeleteMapping("/api/paired-sites")
  public ResponseEntity<Void> unpair(@RequestParam("origin") String origin) {
    return paired.remove(origin) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
  }

  /** A site's origin, as a browser gives it: https, or http on the user's own machine. */
  static boolean isSiteOrigin(@Nullable String origin) {
    if (origin == null) return false;
    try {
      URI uri = URI.create(origin);
      if (uri.getHost() == null || uri.getRawPath() == null || !uri.getRawPath().isEmpty()) return false;
      if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) return false;
      return "https".equals(uri.getScheme())
          || ("http".equals(uri.getScheme())
              && List.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost()));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private String newNonce() {
    byte[] bytes = new byte[24];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String html(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
  }

  private static String page(String origin, String nonce) {
    String site = html(origin);
    return """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Connect Morphy</title>
        <style>
          body { margin: 0; min-height: 100vh; display: grid; place-items: center;
                 font: 15px/1.5 -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
                 background: #faf8f5; color: #2c2c2c; }
          main { max-width: 420px; padding: 32px 36px; background: #fff; border-radius: 8px;
                 box-shadow: 0 2px 12px rgba(0, 0, 0, 0.12); }
          h1 { font-size: 20px; margin: 0 0 12px; }
          .site { font-weight: 600; word-break: break-all; }
          p { margin: 0 0 12px; color: #555; }
          form { display: flex; gap: 10px; justify-content: flex-end; margin-top: 20px; }
          button { font: inherit; padding: 6px 16px; border-radius: 4px; cursor: pointer;
                   border: 1px solid #d6d0c6; background: #fff; }
          button[value=allow] { background: #45403a; border-color: #45403a; color: #fff; }
        </style>
        </head>
        <body>
        <main>
          <h1>Connect to Morphy on this computer?</h1>
          <p><span class="site">%s</span> wants to use the databases on this computer.</p>
          <p>It will see them as one more server, and can read and change them, as the Morphy
             app on this computer can. Only allow sites you trust.</p>
          <form method="post" action="/pair">
            <input type="hidden" name="nonce" value="%s">
            <button type="submit" name="decision" value="deny">Cancel</button>
            <button type="submit" name="decision" value="allow" autofocus>Allow</button>
          </form>
        </main>
        </body>
        </html>
        """
        .formatted(site, html(nonce));
  }
}
