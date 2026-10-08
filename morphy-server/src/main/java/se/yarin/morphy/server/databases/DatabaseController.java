package se.yarin.morphy.server.databases;

import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/databases")
public class DatabaseController {
  private final DatabaseService databaseService;

  public DatabaseController(DatabaseService databaseService) {
    this.databaseService = databaseService;
  }

  /** Get all configured databases. */
  @GetMapping
  public ResponseEntity<DatabaseListResponse> getAllDatabases() {
    List<DatabaseDto> databases = databaseService.getAllDatabase();
    List<DatabaseResponse> response =
        databases.stream()
            .map(DatabaseResponse::of)
            .toList();
    return ResponseEntity.ok(new DatabaseListResponse(response, databaseService.canOpenFiles()));
  }

  /** Get database details by ID. */
  @GetMapping("/{databaseId}")
  public ResponseEntity<DatabaseResponse> getDatabase(@PathVariable String databaseId) {
    DatabaseDto database = databaseService.getDatabaseInfo(databaseId);
    if (database == null) {
      return ResponseEntity.notFound().build();
    }
    return ResponseEntity.ok(DatabaseResponse.of(database));
  }

  /**
   * Open a database file by its path, without adding it to the configuration; only on a server
   * running on the user's own machine (403 otherwise). Its id follows from the path, so opening
   * the same file again gives the same database.
   */
  @PostMapping("/open")
  public ResponseEntity<DatabaseResponse> openDatabase(@RequestBody OpenDatabaseRequest request)
      throws IOException {
    if (request.path() == null || request.path().isBlank()) {
      throw new IllegalArgumentException("The path of the database to open is missing");
    }
    boolean readOnly = request.readOnly() != null && request.readOnly();
    return ResponseEntity.ok(
        DatabaseResponse.of(databaseService.openFile(request.path(), readOnly)));
  }

  /** Refresh a database by forcing it to reload from disk. */
  @PostMapping("/{databaseId}/refresh")
  public ResponseEntity<Void> refreshDatabase(@PathVariable String databaseId) {
    databaseService.refreshDatabase(databaseId);
    return ResponseEntity.noContent().build();
  }

  /**
   * Create a new database at the specified path and register it in the configuration.
   *
   * @param request Request containing database ID, display name, and path
   * @return The created database details
   */
  @PostMapping
  public ResponseEntity<DatabaseResponse> createDatabase(@RequestBody CreateDatabaseRequest request)
      throws IOException {
    databaseService.createDatabase(request.id(), request.displayName(), request.path());
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(DatabaseResponse.of(databaseService.getDatabaseInfo(request.id())));
  }

  /**
   * Register an existing database and add it to the configuration.
   *
   * @param request Request containing database ID, display name, and path
   * @return The registered database details
   */
  @PostMapping("/register")
  public ResponseEntity<DatabaseResponse> registerDatabase(@RequestBody RegisterDatabaseRequest request)
      throws IOException {
    databaseService.registerDatabase(request.id(), request.displayName(), request.path());
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(DatabaseResponse.of(databaseService.getDatabaseInfo(request.id())));
  }

  /**
   * Unregister a database by removing it from the configuration, or forget a file opened by its
   * path. The database files are not deleted from disk.
   *
   * @param databaseId The database ID to unregister
   * @return 204 No Content on success
   */
  @DeleteMapping("/{databaseId}")
  public ResponseEntity<Void> unregisterDatabase(@PathVariable String databaseId)
      throws IOException {
    databaseService.unregisterDatabase(databaseId);
    return ResponseEntity.noContent().build();
  }
}
