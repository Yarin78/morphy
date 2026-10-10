package se.yarin.morphy.server.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Who may sign in to the public server, while it isn't open to all: the emails in a JSON file
 * ({@code app.auth.allowed-emails}, an array of strings), read again whenever it changes, so
 * people are let in or out without a restart. A missing file lets nobody in. The admins ({@code
 * app.auth.admins}) may also build and update the position indexes and use the debug endpoints;
 * they must be allowed too.
 */
@Component
@ConditionalOnProperty("app.auth.enabled")
public class AllowedEmails {
  private static final Logger log = LoggerFactory.getLogger(AllowedEmails.class);

  private final Path file;
  private final Set<String> admins;
  private @Nullable FileTime readModified;
  private Set<String> allowed = Set.of();
  private boolean toldMissing;

  public AllowedEmails(
      @Value("${app.auth.allowed-emails:config/allowed-emails.json}") String file,
      @Value("${app.auth.admins:}") List<String> admins) {
    this.file = Path.of(file).toAbsolutePath();
    this.admins = normalized(admins);
    reloadIfChanged();
  }

  private static Set<String> normalized(List<String> emails) {
    return emails.stream()
        .map(String::trim)
        .filter(email -> !email.isEmpty())
        .map(email -> email.toLowerCase(Locale.ROOT))
        .collect(Collectors.toUnmodifiableSet());
  }

  private synchronized void reloadIfChanged() {
    try {
      FileTime modified = Files.exists(file) ? Files.getLastModifiedTime(file) : null;
      if (modified == null) {
        if (!toldMissing) log.warn("There is no {}: nobody can sign in", file);
        toldMissing = true;
        allowed = Set.of();
        readModified = null;
        return;
      }
      toldMissing = false;
      if (modified.equals(readModified)) {
        return;
      }
      List<String> emails = new ObjectMapper().readValue(file.toFile(), new TypeReference<>() {});
      allowed = normalized(emails);
      readModified = modified;
      log.info("{} email(s) may sign in, from {}", allowed.size(), file);
    } catch (IOException e) {
      // Keep those read before, rather than locking everyone out over a typo
      log.error("Can't read the allowed emails in {}; keeping the {} read before", file, allowed.size(), e);
    }
  }

  /** Whether an email may sign in. */
  public boolean isAllowed(@Nullable String email) {
    if (email == null) return false;
    reloadIfChanged();
    return allowed.contains(email.toLowerCase(Locale.ROOT));
  }

  /** Whether an email is an admin's (and may sign in). */
  public boolean isAdmin(@NotNull String email) {
    return isAllowed(email) && admins.contains(email.toLowerCase(Locale.ROOT));
  }
}
