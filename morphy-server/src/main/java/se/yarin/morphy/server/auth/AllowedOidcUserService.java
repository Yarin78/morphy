package se.yarin.morphy.server.auth;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/** Google's user, if their email is verified and allowed in ({@link AllowedEmails}). */
public class AllowedOidcUserService extends OidcUserService {
  private final AllowedEmails allowed;

  public AllowedOidcUserService(AllowedEmails allowed) {
    this.allowed = allowed;
  }

  @Override
  public OidcUser loadUser(OidcUserRequest request) throws OAuth2AuthenticationException {
    OidcUser user = super.loadUser(request);
    String email = user.getEmail();
    if (email == null || !Boolean.TRUE.equals(user.getEmailVerified())) {
      throw refused("Google didn't give a verified email");
    }
    if (!allowed.isAllowed(email)) {
      throw refused(email + " isn't allowed to use this server yet");
    }
    return user;
  }

  private static OAuth2AuthenticationException refused(String message) {
    return new OAuth2AuthenticationException(new OAuth2Error("access_denied", message, null), message);
  }
}
