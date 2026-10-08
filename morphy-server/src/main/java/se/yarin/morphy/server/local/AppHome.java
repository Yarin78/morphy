package se.yarin.morphy.server.local;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The directory the server keeps its own files in when it runs on a user's machine (the {@code
 * local} profile): the configuration of the user's databases and position indexes, the databases
 * it creates for them, the files it opened, and the {@code run} directory with the running
 * server's port. Set by {@code app.home}; without it (development, the public server) there is
 * none, and relative paths are relative to the working directory.
 *
 * <p>A new home gets a {@code databases.json} with one empty database, "My Games", and an empty
 * {@code position-indexes.json}. Only one server can use a home at a time, since the databases in
 * it can't be shared by two servers; a second one fails to start.
 */
@Component
public class AppHome {
  private static final Logger log = LoggerFactory.getLogger(AppHome.class);

  static final String DEFAULT_DATABASES =
      """
      {
        "my-games": {
          "displayName": "My Games",
          "path": "My Games.2cbh",
          "createIfMissing": true
        }
      }
      """;

  private final @Nullable Path home;
  private @Nullable FileChannel lockChannel;
  private @Nullable FileLock lock;

  public AppHome(@Value("${app.home:}") String home) {
    this.home = home == null || home.isBlank() ? null : Path.of(home).toAbsolutePath().normalize();
    if (this.home != null) {
      initialize(this.home);
    }
  }

  private void initialize(@NotNull Path home) {
    try {
      Files.createDirectories(home.resolve("run"));
      lockChannel =
          FileChannel.open(
              home.resolve("run/lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
      try {
        lock = lockChannel.tryLock();
      } catch (OverlappingFileLockException e) {
        lock = null; // held by this process already
      }
      if (lock == null) {
        lockChannel.close();
        throw new IllegalStateException(
            "Another Morphy server is already using " + home + "; only one can at a time");
      }
      createIfMissing(home.resolve("databases.json"), DEFAULT_DATABASES);
      createIfMissing(home.resolve("position-indexes.json"), "{}\n");
      log.info("Using the Morphy home {}", home);
    } catch (IOException e) {
      throw new UncheckedIOException("Can't set up the Morphy home " + home, e);
    }
  }

  private static void createIfMissing(@NotNull Path file, @NotNull String content)
      throws IOException {
    if (!Files.exists(file)) {
      Files.writeString(file, content);
      log.info("Created {}", file);
    }
  }

  /** The home directory, or null if there is none. */
  public @Nullable Path path() {
    return home;
  }

  /**
   * A path as the server should use it: a relative one is relative to the home, if there is one,
   * and otherwise to the working directory, as it is.
   */
  public @NotNull String resolve(@NotNull String path) {
    if (home == null || Path.of(path).isAbsolute()) {
      return path;
    }
    return home.resolve(path).normalize().toString();
  }

  @PreDestroy
  void release() throws IOException {
    if (lock != null) lock.release();
    if (lockChannel != null) lockChannel.close();
  }
}
