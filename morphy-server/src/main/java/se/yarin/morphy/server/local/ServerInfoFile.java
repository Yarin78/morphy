package se.yarin.morphy.server.local;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Tells how to reach a server running on the user's machine once it listens: logs the address to
 * open it at, with its access token, and writes it to the home's {@code run/server.json}, readable
 * only by the user, for whoever started the server (the desktop app starts it on any free port,
 * {@code server.port=0}, and finds out which from there). The file is removed when the server
 * stops.
 *
 * <p>The file has the {@code port}, the server's {@code pid}, and the {@code url} to open, which
 * includes the token.
 */
@Component
@ConditionalOnProperty("app.local.enabled")
public class ServerInfoFile {
  private static final Logger log = LoggerFactory.getLogger(ServerInfoFile.class);

  private final AppHome appHome;
  private final LocalAccess access;
  private @Nullable Path written;

  public ServerInfoFile(AppHome appHome, LocalAccess access) {
    this.appHome = appHome;
    this.access = access;
  }

  @EventListener
  public void onStarted(WebServerInitializedEvent event) throws IOException {
    int port = event.getWebServer().getPort();
    String url =
        "http://127.0.0.1:" + port + "/?" + LocalAccessFilter.TOKEN_PARAMETER + "=" + access.token();
    log.info("Morphy is running at {}", url);
    if (appHome.path() == null) {
      return;
    }
    Path file = appHome.path().resolve("run/server.json");
    Path temp = appHome.path().resolve("run/server.json.tmp");
    Files.deleteIfExists(temp);
    Files.createFile(
        temp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    new ObjectMapper()
        .writerWithDefaultPrettyPrinter()
        .writeValue(
            temp.toFile(), Map.of("port", port, "pid", ProcessHandle.current().pid(), "url", url));
    // Moved in place, so a reader never sees a half-written file
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    written = file;
  }

  @PreDestroy
  void remove() throws IOException {
    if (written != null) Files.deleteIfExists(written);
  }
}
