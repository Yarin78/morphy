package se.yarin.morphy.server.auth;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

/**
 * What happens after signing in with Google. Signed in, the user gets the server's own token in a
 * cookie, and goes back to where they were going (a token for another site, see {@link
 * AuthController#token}), else to the web app; the session the sign-in needed is dropped, as the
 * token is all the server goes by from then on. Refused (not on the list), they go to the web app
 * with why, in its {@code login-error} parameter.
 */
public class LoginHandlers {
  private LoginHandlers() {}

  public static AuthenticationSuccessHandler success(AuthTokens tokens, String webAppUrl) {
    SavedRequestAwareAuthenticationSuccessHandler then = new SavedRequestAwareAuthenticationSuccessHandler();
    then.setDefaultTargetUrl(webAppUrl);
    return (HttpServletRequest request, HttpServletResponse response, Authentication authentication) -> {
      OidcUser oidc = (OidcUser) authentication.getPrincipal();
      String token = tokens.issue(new AuthTokens.User(oidc.getEmail(), oidc.getFullName()));
      response.addHeader(
          HttpHeaders.SET_COOKIE,
          AuthController.authCookie(request, token, AuthTokens.LIFETIME.toSeconds()).toString());
      then.onAuthenticationSuccess(request, response, authentication);
      HttpSession session = request.getSession(false);
      if (session != null) session.invalidate();
    };
  }

  public static AuthenticationFailureHandler failure(String webAppUrl) {
    return (HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
        -> {
      String separator = webAppUrl.contains("?") ? "&" : "?";
      response.sendRedirect(
          webAppUrl
              + separator
              + "login-error="
              + URLEncoder.encode(e.getMessage(), StandardCharsets.UTF_8));
    };
  }
}
