package se.yarin.morphy.server.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/**
 * The tokens the public server issues once someone has signed in with Google: JWTs signed with
 * the server's own secret ({@code app.auth.token-secret}, at least 32 characters), naming the
 * email and the name. The web app on the server's site has its token in a cookie; other clients
 * (the desktop app, the companion's web app) send it as a bearer token. Without a configured
 * secret, one is made at every start, and everyone has to sign in again after a restart.
 */
@Component
@ConditionalOnProperty("app.auth.enabled")
public class AuthTokens {
  private static final Logger log = LoggerFactory.getLogger(AuthTokens.class);

  /** How long a token is good for */
  public static final Duration LIFETIME = Duration.ofDays(30);

  /** A signed-in user, as a token names them */
  public record User(@NotNull String email, @Nullable String name) {}

  private final JwtEncoder encoder;
  private final JwtDecoder decoder;
  private final String issuer;

  public AuthTokens(
      @Value("${app.auth.token-secret:}") String secret, @Value("${app.server.id:morphy}") String issuer) {
    SecretKey key = new SecretKeySpec(secretBytes(secret), "HmacSHA256");
    this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    this.issuer = issuer;
  }

  private static byte[] secretBytes(String secret) {
    if (secret != null && !secret.isBlank()) {
      byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
      if (bytes.length < 32) {
        throw new IllegalStateException("app.auth.token-secret must be at least 32 characters");
      }
      return bytes;
    }
    log.warn("No app.auth.token-secret: made one for this run; everyone signs in again after a restart");
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return bytes;
  }

  /** A new token for a user. */
  public @NotNull String issue(@NotNull User user) {
    Instant now = Instant.now();
    JwtClaimsSet.Builder claims =
        JwtClaimsSet.builder()
            .issuer(issuer)
            .subject(user.email())
            .issuedAt(now)
            .expiresAt(now.plus(LIFETIME));
    if (user.name() != null) claims.claim("name", user.name());
    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
    return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
  }

  /** The user a token names, if it's one of this server's and still good. */
  public @Nullable User verify(@Nullable String token) {
    if (token == null || token.isBlank()) return null;
    try {
      Jwt jwt = decoder.decode(token);
      if (!issuer.equals(jwt.getClaimAsString("iss")) || jwt.getSubject() == null) return null;
      return new User(jwt.getSubject(), jwt.getClaimAsString("name"));
    } catch (JwtException e) {
      return null;
    }
  }
}
