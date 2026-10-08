package se.yarin.morphy.server.databases;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import se.yarin.morphy.DatabaseCbh;

/** Database files opened by their path, without adding them to the configuration. */
class OpenFilesTest {

  @TempDir Path tempDir;

  private Path recentFiles;
  private DatabaseService service;

  private DatabaseService newService(boolean openFilesAllowed) {
    DatabaseService s =
        new DatabaseService(
            "", 600000L, null, null, openFilesAllowed, recentFiles.toString());
    s.init();
    return s;
  }

  private Path createDatabase(String name) throws Exception {
    File file = tempDir.resolve(name).toFile();
    DatabaseCbh.create(file, false).close();
    return file.toPath();
  }

  @BeforeEach
  void setUp() {
    recentFiles = tempDir.resolve("recent-files.json");
    service = newService(true);
  }

  @Test
  void anOpenedFileGetsAnIdFromItsPath() throws Exception {
    Path file = createDatabase("mine.cbh");

    DatabaseDto opened = service.openFile(file.toString(), false);

    assertTrue(opened.id().matches("file-[0-9a-f]{16}"), opened.id());
    assertEquals(DatabaseService.fileId(file.toRealPath()), opened.id());
    assertEquals("mine.cbh", opened.displayName());
    assertEquals(file.toRealPath().toString(), opened.path());
    assertEquals(DatabaseSource.FILE, opened.source());
    assertFalse(opened.readOnly());
    assertEquals(0L, (long) service.read(opened.id(), db -> db.gameCount()));
  }

  @Test
  void openingAFileAgainGivesTheSameDatabase() throws Exception {
    Path file = createDatabase("mine.cbh");
    Path link = Files.createSymbolicLink(tempDir.resolve("link.cbh"), file);

    String id = service.openFile(file.toString(), false).id();

    assertEquals(id, service.openFile(link.toString(), false).id());
    assertEquals(1, service.getAllDatabase().size());
  }

  @Test
  void theMostRecentlyOpenedFileIsListedFirst() throws Exception {
    String first = service.openFile(createDatabase("first.cbh").toString(), false).id();
    String second = service.openFile(createDatabase("second.cbh").toString(), false).id();
    assertEquals(
        List.of(second, first), service.getAllDatabase().stream().map(DatabaseDto::id).toList());

    service.openFile(tempDir.resolve("first.cbh").toString(), false);
    assertEquals(
        List.of(first, second), service.getAllDatabase().stream().map(DatabaseDto::id).toList());
  }

  @Test
  void openedFilesAreRemembered() throws Exception {
    Path file = createDatabase("mine.cbh");
    String id = service.openFile(file.toString(), true).id();
    service.cleanup();

    DatabaseService restarted = newService(true);

    DatabaseDto remembered = restarted.getDatabaseInfo(id);
    assertNotNull(remembered);
    assertEquals(DatabaseSource.FILE, remembered.source());
    assertTrue(remembered.readOnly());
    assertEquals(0L, (long) restarted.read(id, db -> db.gameCount()));
  }

  @Test
  void unregisteringAnOpenedFileForgetsIt() throws Exception {
    Path file = createDatabase("mine.cbh");
    String id = service.openFile(file.toString(), false).id();

    service.unregisterDatabase(id);

    assertTrue(service.getAllDatabase().isEmpty());
    assertTrue(Files.exists(file));
    assertTrue(newService(true).getAllDatabase().isEmpty());
  }

  @Test
  void registeringAnOpenedFileMakesItAConfiguredDatabase() throws Exception {
    Path file = createDatabase("mine.cbh");
    service.openFile(file.toString(), false);

    service.registerDatabase("mine", "Mine", file.toString());

    List<DatabaseDto> all = service.getAllDatabase();
    assertEquals(1, all.size());
    assertEquals("mine", all.getFirst().id());
    assertEquals(DatabaseSource.CONFIG, all.getFirst().source());
    // Opening it by its path gives the configured database
    assertEquals("mine", service.openFile(file.toString(), false).id());
  }

  @Test
  void aMissingFileIsRefused() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.openFile(tempDir.resolve("none.cbh").toString(), false));
  }

  @Test
  void aFileThatIsNoDatabaseIsRefused() throws Exception {
    Path file = Files.writeString(tempDir.resolve("notes.txt"), "not a database");

    assertThrows(IllegalArgumentException.class, () -> service.openFile(file.toString(), false));
    assertTrue(service.getAllDatabase().isEmpty());
  }

  @Test
  void aServerThatDoesntOpenFilesRefuses() throws Exception {
    Path file = createDatabase("mine.cbh");
    DatabaseService refusing = newService(false);

    ResponseStatusException e =
        assertThrows(
            ResponseStatusException.class, () -> refusing.openFile(file.toString(), false));
    assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
  }

  @Test
  void aConfiguredDatabaseCantHaveTheIdOfAFile() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.registerDatabase("file-1234", "Sneaky", tempDir.toString()));
  }
}
