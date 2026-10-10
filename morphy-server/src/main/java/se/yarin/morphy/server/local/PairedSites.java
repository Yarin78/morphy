package se.yarin.morphy.server.local;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The sites whose web app the user let use this server (see {@link PairingController}): their
 * pages may call its API (CORS), with its access token, which pairing handed them. Kept in the
 * home's {@code paired-sites.json}.
 */
@Component
@ConditionalOnProperty("app.local.enabled")
public class PairedSites {
  private static final Logger log = LoggerFactory.getLogger(PairedSites.class);

  private final @Nullable Path file;
  private final Set<String> origins = new LinkedHashSet<>();
  private final ObjectMapper mapper = new ObjectMapper();

  public PairedSites(AppHome home) {
    this.file = home.path() != null ? home.path().resolve("paired-sites.json") : null;
    if (file != null && Files.isRegularFile(file)) {
      try {
        origins.addAll(mapper.readValue(file.toFile(), new TypeReference<List<String>>() {}));
      } catch (IOException e) {
        log.error("Can't read the paired sites in {}", file, e);
      }
    }
  }

  public synchronized boolean contains(@Nullable String origin) {
    return origin != null && origins.contains(origin);
  }

  public synchronized @NotNull List<String> list() {
    return new ArrayList<>(origins);
  }

  public synchronized void add(@NotNull String origin) {
    if (origins.add(origin)) {
      save();
      log.info("Paired with {}", origin);
    }
  }

  public synchronized boolean remove(@NotNull String origin) {
    boolean removed = origins.remove(origin);
    if (removed) {
      save();
      log.info("No longer paired with {}", origin);
    }
    return removed;
  }

  private void save() {
    if (file == null) return;
    try {
      mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), origins);
    } catch (IOException e) {
      throw new UncheckedIOException("Can't save the paired sites in " + file, e);
    }
  }
}
