package se.yarin.morphy.server.local;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The token that gives access to a server running on the user's machine. A server listening on
 * 127.0.0.1 can still be reached by any program on the machine, and by any web page the user
 * visits, so every request must carry it (see {@link LocalAccessFilter}).
 *
 * <p>The token is {@code app.local.token} when it's given, as the desktop app does, which makes a
 * new one every time it starts the server. Otherwise it's kept in the home's {@code access-token}
 * file, readable only by the user, so that it stays the same across restarts (pairing a browser
 * with the server is then done once).
 */
@Component
@ConditionalOnProperty("app.local.enabled")
public class LocalAccess {
  private static final Logger log = LoggerFactory.getLogger(LocalAccess.class);

  private final @NotNull String token;

  public LocalAccess(AppHome appHome, @Value("${app.local.token:}") String token) {
    if (token != null && !token.isBlank()) {
      this.token = token;
    } else if (appHome.path() != null) {
      this.token = storedToken(appHome.path().resolve("access-token"));
    } else {
      this.token = newToken();
      log.info("No home to keep the access token in; made one for this run");
    }
  }

  private static @NotNull String storedToken(@NotNull Path file) {
    try {
      if (Files.isRegularFile(file)) {
        String stored = Files.readString(file, StandardCharsets.UTF_8).trim();
        if (!stored.isEmpty()) return stored;
      }
      String token = newToken();
      Files.deleteIfExists(file);
      Files.createFile(
          file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
      Files.writeString(file, token, StandardCharsets.UTF_8);
      log.info("Made a new access token, kept in {}", file);
      return token;
    } catch (IOException e) {
      throw new UncheckedIOException("Can't read or write the access token in " + file, e);
    }
  }

  private static @NotNull String newToken() {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public @NotNull String token() {
    return token;
  }

  /** Whether a token is this one, compared in constant time. */
  public boolean matches(@Nullable String candidate) {
    return candidate != null
        && MessageDigest.isEqual(
            candidate.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
  }
}
