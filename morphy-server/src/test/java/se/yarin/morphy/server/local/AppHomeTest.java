package se.yarin.morphy.server.local;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppHomeTest {

  @TempDir Path tempDir;

  @Test
  void aNewHomeGetsTheDefaultConfiguration() throws Exception {
    Path dir = tempDir.resolve("Morphy");
    AppHome home = new AppHome(dir.toString());
    try {
      assertEquals(AppHome.DEFAULT_DATABASES, Files.readString(dir.resolve("databases.json")));
      assertTrue(Files.isRegularFile(dir.resolve("position-indexes.json")));
      assertTrue(Files.isDirectory(dir.resolve("run")));
    } finally {
      home.release();
    }
  }

  @Test
  void anExistingConfigurationIsKept() throws Exception {
    Files.writeString(tempDir.resolve("databases.json"), "{}");
    AppHome home = new AppHome(tempDir.toString());
    try {
      assertEquals("{}", Files.readString(tempDir.resolve("databases.json")));
    } finally {
      home.release();
    }
  }

  @Test
  void relativePathsAreRelativeToTheHome() throws Exception {
    AppHome home = new AppHome(tempDir.toString());
    try {
      assertEquals(tempDir.resolve("My Games.2cbh").toString(), home.resolve("My Games.2cbh"));
      assertEquals("/elsewhere/x.cbh", home.resolve("/elsewhere/x.cbh"));
    } finally {
      home.release();
    }
  }

  @Test
  void withoutAHomePathsAreAsTheyAre() {
    AppHome home = new AppHome("");
    assertNull(home.path());
    assertEquals("test-databases/x.cbh", home.resolve("test-databases/x.cbh"));
  }

  @Test
  void onlyOneServerCanUseAHome() throws Exception {
    AppHome home = new AppHome(tempDir.toString());
    try {
      assertThrows(IllegalStateException.class, () -> new AppHome(tempDir.toString()));
    } finally {
      home.release();
    }
    // Once released, it can be used again
    new AppHome(tempDir.toString()).release();
  }
}
