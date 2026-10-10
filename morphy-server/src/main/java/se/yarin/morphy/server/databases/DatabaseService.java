package se.yarin.morphy.server.databases;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import se.yarin.morphy.api.AccessMode;
import se.yarin.morphy.api.Database;
import se.yarin.morphy.api.Databases;
import se.yarin.morphy.server.GlobalExceptionHandler;
import se.yarin.morphy.server.config.DatabaseConfig;
import se.yarin.morphy.server.local.AppHome;

/**
 * The databases the server serves: those of its configuration ({@code databases.json} and the
 * {@code .local} file next to it), and, when the server runs on the user's machine, the database
 * files the user opened without adding them to the configuration (see {@link #openFile}). Both are
 * opened on first use.
 */
@Service
public class DatabaseService {
  private static final Logger log = LoggerFactory.getLogger(DatabaseService.class);
  private static final DateTimeFormatter ISO_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

  /** The prefix of the ids of opened files, which no configured database's id may start with */
  public static final String FILE_ID_PREFIX = "file-";

  /** How many opened files are remembered; opening another forgets the least recently opened */
  static final int MAX_RECENT_FILES = 50;

  private final ObjectMapper objectMapper;
  private final AppHome appHome;
  // In the order they are listed: the configured ones, then the opened files, most recent first
  private final Map<String, DatabaseState> databaseStates =
      Collections.synchronizedMap(new LinkedHashMap<>());

  @Value("${app.databases.config:}")
  private String databasesConfigPath;

  @Value("${app.databases.freshness-check-interval:600000}") // 10 minutes in milliseconds
  private long freshnessCheckInterval;

  @Value("${app.databases.allowed-paths:}")
  private List<String> allowedPaths;

  @Value("${app.databases.allowed-create-paths:}")
  private List<String> allowedCreatePaths;

  /** Whether database files can be opened by their path; only on the user's own machine */
  @Value("${app.databases.open-files:false}")
  private boolean openFilesAllowed;

  /** Where the opened files are remembered; empty to not remember them */
  @Value("${app.databases.recent-files:}")
  private String recentFilesPath;

  @Autowired
  public DatabaseService(AppHome appHome) {
    this.objectMapper = new ObjectMapper();
    this.appHome = appHome;
  }

  /**
   * Package-private constructor for testing. Allows direct configuration of service properties
   * without needing Spring property injection.
   */
  DatabaseService(
      String configPath,
      long freshnessInterval,
      List<String> allowedPaths,
      List<String> allowedCreatePaths) {
    this(configPath, freshnessInterval, allowedPaths, allowedCreatePaths, false, "");
  }

  /** Package-private constructor for testing, with opening files allowed or not. */
  DatabaseService(
      String configPath,
      long freshnessInterval,
      List<String> allowedPaths,
      List<String> allowedCreatePaths,
      boolean openFilesAllowed,
      String recentFilesPath) {
    this.objectMapper = new ObjectMapper();
    this.appHome = new AppHome("");
    this.openFilesAllowed = openFilesAllowed;
    this.recentFilesPath = recentFilesPath;
    this.databasesConfigPath = configPath;
    this.freshnessCheckInterval = freshnessInterval;
    this.allowedPaths = allowedPaths != null ? allowedPaths : List.of();
    this.allowedCreatePaths = allowedCreatePaths != null ? allowedCreatePaths : List.of();
  }

  /**
   * Runs a read operation against a database. The database is opened on first use, and reopened
   * when it may have been changed on disk.
   *
   * @param databaseId the database ID
   * @param operation the operation
   * @return the result of the operation
   * @throws IllegalArgumentException if the database ID is unknown
   * @throws IllegalStateException if the database could not be opened
   */
  public <T> T read(@NotNull String databaseId, @NotNull Function<Database, T> operation) {
    return operation.apply(getDatabase(databaseId));
  }

  /**
   * Runs a write operation against a database, and records the database file's new modification
   * time so that the service's own change doesn't trigger a reopen.
   *
   * @param databaseId the database ID
   * @param operation the operation
   * @return the result of the operation
   * @throws IllegalArgumentException if the database ID is unknown
   * @throws IllegalStateException if the database is read-only or could not be opened
   */
  public <T> T write(@NotNull String databaseId, @NotNull Function<Database, T> operation) {
    DatabaseState state = databaseStates.get(databaseId);
    if (state != null && state.config.isReadOnly()) {
      throw new IllegalStateException("Database '" + databaseId + "' is read-only");
    }
    Database db = getDatabase(databaseId);
    T result = operation.apply(db);

    // Update lastModifiedTime to prevent unnecessary reopening after internal write
    state.lastModifiedTime = new File(state.config.getPath()).lastModified();
    return result;
  }

  private @NotNull Database getDatabase(@NotNull String databaseId) {
    ensureDatabaseIsOpenAndFresh(databaseId);

    DatabaseState state = databaseStates.get(databaseId);
    if (state == null) {
      throw new IllegalArgumentException("Unknown database ID: " + databaseId);
    }
    if (state.database == null) {
      Exception cause = state.openFailure;
      throw new IllegalStateException(
          "Database '"
              + databaseId
              + "' failed to open ("
              + state.config.getPath()
              + ")"
              + (cause != null ? ": " + cause : ""),
          cause);
    }

    state.lastAccessTime = System.currentTimeMillis();
    return state.database;
  }

  /**
   * Get all configured databases.
   *
   * @return List of database DTOs in the order they were configured
   */
  public List<DatabaseDto> getAllDatabase() {
    synchronized (databaseStates) {
      // LinkedHashMap preserves insertion order
      return databaseStates.values().stream().map(DatabaseState::toDto).toList();
    }
  }

  /** Whether database files can be opened by their path ({@link #openFile}). */
  public boolean canOpenFiles() {
    return openFilesAllowed;
  }

  /** A database, or null if there is none with the id. */
  public @Nullable DatabaseDto getDatabaseInfo(@NotNull String databaseId) {
    DatabaseState state = databaseStates.get(databaseId);
    return state != null ? state.toDto() : null;
  }

  /**
   * Force a database to refresh by closing and reopening it. Useful when you know the database has
   * been modified externally.
   *
   * @param databaseId The database ID to refresh
   * @throws IllegalArgumentException if the database ID is unknown
   */
  public void refreshDatabase(@NotNull String databaseId) {
    DatabaseState state = databaseStates.get(databaseId);
    if (state == null) {
      throw new IllegalArgumentException("Unknown database ID: " + databaseId);
    }

    log.info("Manually refreshing database '{}'", databaseId);
    reopenDatabaseFile(databaseId, state);
  }

  private static class DatabaseState {
    final @NotNull DatabaseConfig config;
    final @NotNull DatabaseSource source;
    @Nullable Database database; // null = not yet opened or was closed
    @Nullable Exception openFailure; // why the last attempt to open it failed
    long lastModifiedTime;

    long lastAccessTime;

    DatabaseState(@NotNull DatabaseConfig config) {
      this(config, DatabaseSource.CONFIG);
    }

    DatabaseState(@NotNull DatabaseConfig config, @NotNull DatabaseSource source) {
      this.config = config;
      this.source = source;
      this.database = null;
      this.lastModifiedTime = 0;
      this.lastAccessTime = System.currentTimeMillis();
    }

    DatabaseDto toDto() {
      return new DatabaseDto(
          config.getId(), config.getDisplayName(), config.getPath(), config.isReadOnly(), source);
    }
  }

  private String formatTimestamp(long timestamp) {
    if (timestamp == 0) {
      return "N/A";
    }
    LocalDateTime dateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault());
    return dateTime.format(ISO_FORMATTER);
  }

  @PostConstruct
  public void init() {
    initConfiguredDatabases();
    initRecentFiles();
  }

  private void initConfiguredDatabases() {
    if (databasesConfigPath == null || databasesConfigPath.isEmpty()) {
      log.info(
          "No database configuration path specified. Database config changes will not be persisted.");
      return;
    }

    // Validate that config file exists
    File configFile = new File(databasesConfigPath);
    if (!configFile.exists()) {
      throw new IllegalStateException(
          "Database configuration file does not exist: " + databasesConfigPath
          + ". Create the file or set app.databases.config to empty string for in-memory only mode.");
    }
    if (!configFile.isFile()) {
      throw new IllegalStateException(
          "Database configuration path is not a file: " + databasesConfigPath);
    }

    try {
      Map<String, DatabaseConfig> configs = loadDatabaseConfigurations();

      if (configs.isEmpty()) {
        log.warn("No chess databases configured in {}", databasesConfigPath);
        return;
      }

      // Create database states for all configured databases (lazy opening)
      for (Map.Entry<String, DatabaseConfig> entry : configs.entrySet()) {
        String databaseId = entry.getKey();
        DatabaseConfig config = entry.getValue();
        if (databaseId.startsWith(FILE_ID_PREFIX)) {
          throw new IllegalStateException(
              "The id of database '" + databaseId + "' can't start with " + FILE_ID_PREFIX);
        }
        config.setId(databaseId); // Set the ID from the map key
        config.setPath(appHome.resolve(config.getPath()));
        databaseStates.put(databaseId, new DatabaseState(config));
      }

      log.info(
          "Initialized {} chess database configuration(s) (databases will be opened on first access)",
          databaseStates.size());
    } catch (Exception e) {
      log.error("Failed to load database configurations from {}", databasesConfigPath, e);
      throw new IllegalStateException("Failed to initialize database configurations", e);
    }
  }

  /**
   * The databases of the shared configuration file, followed by those of the local one next to
   * it, if there is one (see {@link #localConfigFile()}). A local entry replaces a shared one with
   * the same id.
   */
  private Map<String, DatabaseConfig> loadDatabaseConfigurations() throws IOException {
    if (databasesConfigPath == null || databasesConfigPath.isEmpty()) {
      return new LinkedHashMap<>();
    }

    File configFile = new File(databasesConfigPath);

    if (!configFile.exists()) {
      log.error("Database configuration file not found: {}", databasesConfigPath);
      return new LinkedHashMap<>();
    }

    Map<String, DatabaseConfig> configs = readConfigFile(configFile);
    log.info("Loaded {} database configuration(s) from {}", configs.size(), databasesConfigPath);
    File localFile = localConfigFile();
    if (localFile != null && localFile.isFile()) {
      Map<String, DatabaseConfig> local = readConfigFile(localFile);
      configs.putAll(local);
      log.info("Loaded {} local database configuration(s) from {}", local.size(), localFile);
    }
    return configs;
  }

  /**
   * The configuration file of the databases that aren't shared, like personal ones: {@code
   * databases.local.json} next to {@code databases.json}, kept out of version control. Databases
   * registered or created through the service are added to it. Null in in-memory only mode.
   */
  private @Nullable File localConfigFile() {
    if (databasesConfigPath == null || databasesConfigPath.isEmpty()) {
      return null;
    }
    File configFile = new File(databasesConfigPath).getAbsoluteFile();
    String name = configFile.getName();
    int dot = name.lastIndexOf('.');
    String localName =
        dot > 0 ? name.substring(0, dot) + ".local" + name.substring(dot) : name + ".local";
    return new File(configFile.getParentFile(), localName);
  }

  private Map<String, DatabaseConfig> readConfigFile(@NotNull File file) throws IOException {
    // Use LinkedHashMap to preserve insertion order from JSON
    return objectMapper.readValue(
        file, new TypeReference<LinkedHashMap<String, DatabaseConfig>>() {});
  }

  private void writeConfigFile(@NotNull File file, @NotNull Map<String, DatabaseConfig> configs)
      throws IOException {
    try {
      objectMapper.writerWithDefaultPrettyPrinter().writeValue(file, configs);
      log.info("Updated database configuration file: {}", file);
    } catch (IOException e) {
      log.error("Failed to write database configuration to {}", file, e);
      throw new IOException("Failed to save database configuration: " + e.getMessage(), e);
    }
  }

  private void openDatabaseFile(@NotNull String databaseId, @NotNull DatabaseState state) {
    File dbFile = new File(state.config.getPath());

    // Create the database if it doesn't exist, but only if the configuration asks for it
    if (!dbFile.exists()) {
      if (!state.config.isCreateIfMissing()) {
        log.error("Database file not found for '{}': {}", databaseId, state.config.getPath());
        return;
      }
      try {
        log.info(
            "Database file not found for '{}', creating new database at: {}",
            databaseId,
            state.config.getPath());
        File parentDir = dbFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
          if (!parentDir.mkdirs()) {
            log.warn("Failed to create parent directories for '{}'", databaseId);
          }
        }
        Databases.create(dbFile).close();
        log.info("Successfully created new database '{}'", databaseId);
      } catch (Exception e) {
        log.error("Failed to create database '{}': {}", databaseId, state.config.getPath(), e);
        return;
      }
    }

    try {
      AccessMode mode = state.config.isReadOnly() ? AccessMode.READ_ONLY : AccessMode.READ_WRITE;
      state.database = Databases.open(dbFile, mode);
      state.openFailure = null;
      state.lastModifiedTime = dbFile.lastModified();
      log.info(
          "Successfully opened chess database '{}' ({}): {} (last modified: {})",
          databaseId,
          state.config.getDisplayName(),
          state.config.getPath(),
          formatTimestamp(state.lastModifiedTime));
    } catch (Exception e) {
      log.error("Failed to open chess database '{}': {}", databaseId, state.config.getPath(), e);
      state.database = null;
      state.openFailure = e;
    }
  }

  private void reopenDatabaseFile(@NotNull String databaseId, @NotNull DatabaseState state) {
    if (state.database != null) {
      try {
        state.database.close();
        log.info("Closed database '{}' before reopening", databaseId);
      } catch (Exception e) {
        log.warn("Error closing database '{}' before reopening", databaseId, e);
      }
      state.database = null;
    }

    openDatabaseFile(databaseId, state);
  }

  private void ensureDatabaseIsOpenAndFresh(@NotNull String databaseId) {
    DatabaseState state = databaseStates.get(databaseId);
    if (state == null) {
      throw new IllegalArgumentException("Unknown database ID: " + databaseId);
    }

    // If database is not open yet, open it (lazy opening)
    if (state.database == null) {
      log.info("Database '{}' not yet opened, opening lazily", databaseId);
      openDatabaseFile(databaseId, state);
      return;
    }

    // Check if file was deleted (edge case)
    File dbFile = new File(state.config.getPath());
    if (!dbFile.exists()) {
      if (state.database != null) {
        try {
          state.database.close();
          log.info("Database file deleted for '{}', closed database", databaseId);
        } catch (Exception e) {
          log.warn("Error closing database '{}' after file deletion", databaseId, e);
        }
        state.database = null;
      }
      return;
    }

    // Check if enough time has passed since last access - reopen for freshness
    long timeSinceLastAccess = System.currentTimeMillis() - state.lastAccessTime;
    if (timeSinceLastAccess >= freshnessCheckInterval) {
      log.info(
          "Database '{}' hasn't been accessed in {} ms, reopening for freshness",
          databaseId,
          timeSinceLastAccess);
      reopenDatabaseFile(databaseId, state);
    }
  }

  @PreDestroy
  public void cleanup() {
    synchronized (databaseStates) {
      for (Map.Entry<String, DatabaseState> entry : databaseStates.entrySet()) {
        String databaseId = entry.getKey();
        DatabaseState state = entry.getValue();
        if (state.database != null) {
          try {
            state.database.close();
            log.info("Closed chess database '{}'", databaseId);
          } catch (Exception e) {
            log.error("Error closing database '{}'", databaseId, e);
          }
        }
      }
      databaseStates.clear();
    }
  }

  public DatabaseConfig getDatabaseConfig(@NotNull String databaseId) {
    DatabaseState state = databaseStates.get(databaseId);
    return state != null ? state.config : null;
  }

  /**
   * Creates a new database at the specified path and registers it in the configuration.
   *
   * @param databaseId Unique identifier for the database
   * @param displayName Human-readable name for the database
   * @param path File system path where the database should be created
   * @throws IllegalArgumentException if databaseId already exists, path is not allowed, or is
   *     invalid
   * @throws IOException if database creation or config file update fails
   */
  public void createDatabase(
      @NotNull String databaseId, @NotNull String displayName, @NotNull String path)
      throws IOException {
    validateDatabaseId(databaseId);
    validateCreatePath(path);

    File dbFile = new File(path);

    // Create the database file
    try {
      log.info("Creating new database '{}' at: {}", databaseId, path);
      File parentDir = dbFile.getParentFile();
      if (parentDir != null && !parentDir.exists()) {
        if (!parentDir.mkdirs()) {
          throw new IOException("Failed to create parent directories for " + path);
        }
      }

      Databases.create(dbFile).close();
      log.info("Successfully created new database '{}'", databaseId);
    } catch (IOException e) {
      log.error("Failed to create database '{}' at {}", databaseId, path, e);
      throw new IOException("Failed to create database: " + e.getMessage(), e);
    }

    // Register the database in config and memory
    registerDatabaseInternal(databaseId, displayName, path);
  }

  /**
   * Registers an existing database and adds it to the configuration.
   *
   * @param databaseId Unique identifier for the database
   * @param displayName Human-readable name for the database
   * @param path File system path to the existing database
   * @throws IllegalArgumentException if databaseId already exists, database file doesn't exist,
   *     path is not allowed, or is invalid
   * @throws IOException if config file update fails
   */
  public void registerDatabase(
      @NotNull String databaseId, @NotNull String displayName, @NotNull String path)
      throws IOException {
    validateDatabaseId(databaseId);
    validateRegisterPath(path);

    File dbFile = new File(path);
    if (!dbFile.exists()) {
      throw new IllegalArgumentException("Database file does not exist: " + path);
    }

    log.info("Registering existing database '{}' at: {}", databaseId, path);
    registerDatabaseInternal(databaseId, displayName, path);
  }

  private void validateDatabaseId(@NotNull String databaseId) {
    if (databaseId.trim().isEmpty()) {
      throw new IllegalArgumentException("Database ID cannot be empty");
    }
    if (databaseId.startsWith(FILE_ID_PREFIX)) {
      throw new IllegalArgumentException("Database ID cannot start with " + FILE_ID_PREFIX);
    }
    if (databaseStates.containsKey(databaseId)) {
      throw new IllegalArgumentException("Database ID already exists: " + databaseId);
    }
  }

  /**
   * Validates that a path is allowed for creating new databases. Path must be exactly one of the
   * configured allowed create paths (not a subdirectory).
   *
   * @param path The path to validate
   * @throws IllegalArgumentException if path is not allowed
   */
  private void validateCreatePath(@NotNull String path) {
    if (allowedCreatePaths == null || allowedCreatePaths.isEmpty()) {
      log.warn("No allowed create paths configured - allowing all paths");
      return;
    }

    try {
      File dbFile = new File(path);
      File parentDir = dbFile.getParentFile();
      if (parentDir == null) {
        throw new IllegalArgumentException("Invalid database path: " + path);
      }

      String canonicalParentPath = parentDir.getCanonicalPath();

      for (String allowedPath : allowedCreatePaths) {
        File allowedDir = new File(allowedPath);
        String canonicalAllowedPath = allowedDir.getCanonicalPath();

        if (canonicalParentPath.equals(canonicalAllowedPath)) {
          return; // Path is valid
        }
      }

      throw new IllegalArgumentException(
          "Database creation not allowed in path: "
              + path
              + ". Must be in one of the configured allowed create paths.");
    } catch (IOException e) {
      throw new IllegalArgumentException("Failed to validate path: " + path, e);
    }
  }

  /**
   * Validates that a path is allowed for registering existing databases. Path must be within (or
   * be) one of the configured allowed paths or any subdirectory.
   *
   * @param path The path to validate
   * @throws IllegalArgumentException if path is not allowed
   */
  private void validateRegisterPath(@NotNull String path) {
    if (allowedPaths == null || allowedPaths.isEmpty()) {
      log.warn("No allowed paths configured - allowing all paths");
      return;
    }

    try {
      File dbFile = new File(path);
      String canonicalDbPath = dbFile.getCanonicalPath();

      for (String allowedPath : allowedPaths) {
        File allowedDir = new File(allowedPath);
        String canonicalAllowedPath = allowedDir.getCanonicalPath();

        // Check if the database path is within the allowed path or any subdirectory
        if (canonicalDbPath.startsWith(canonicalAllowedPath + File.separator)
            || canonicalDbPath.equals(canonicalAllowedPath)) {
          return; // Path is valid
        }
      }

      throw new IllegalArgumentException(
          "Database registration not allowed for path: "
              + path
              + ". Must be within one of the configured allowed paths.");
    } catch (IOException e) {
      throw new IllegalArgumentException("Failed to validate path: " + path, e);
    }
  }

  private void registerDatabaseInternal(
      @NotNull String databaseId, @NotNull String displayName, @NotNull String path)
      throws IOException {
    // A file opened by its path is now a configured database instead
    forgetOpenedFile(path);

    // Create config
    DatabaseConfig config = new DatabaseConfig(databaseId, displayName, path);

    // Add to in-memory state
    DatabaseState state = new DatabaseState(config);
    databaseStates.put(databaseId, state);

    // Update config file
    saveDatabaseConfiguration(databaseId, config);

    log.info(
        "Successfully registered database '{}' ({}) at: {}",
        databaseId,
        displayName,
        path);
  }

  /**
   * Unregisters a database by removing it from the configuration and closing it if open. The
   * database files are not deleted from disk.
   *
   * @param databaseId The database ID to unregister
   * @throws IllegalArgumentException if the database ID is unknown
   * @throws IOException if config file update fails
   */
  public void unregisterDatabase(@NotNull String databaseId) throws IOException {
    DatabaseState state = databaseStates.get(databaseId);
    if (state == null) {
      throw new IllegalArgumentException("Unknown database ID: " + databaseId);
    }

    log.info("Unregistering database '{}'", databaseId);

    close(databaseId, state);

    // Remove from in-memory state
    databaseStates.remove(databaseId);

    // Remove from config file, or from the opened files
    if (state.source == DatabaseSource.FILE) {
      saveRecentFiles();
    } else {
      removeDatabaseConfiguration(databaseId);
    }

    log.info("Successfully unregistered database '{}'", databaseId);
  }

  /** Adds a database to the local configuration file, creating it if need be. */
  private void saveDatabaseConfiguration(
      @NotNull String databaseId, @NotNull DatabaseConfig config) throws IOException {
    File localFile = localConfigFile();
    // If no config path specified, skip persisting (in-memory only mode)
    if (localFile == null) {
      log.debug("Skipping database configuration persistence (in-memory only mode)");
      return;
    }

    Map<String, DatabaseConfig> configs =
        localFile.isFile() ? readConfigFile(localFile) : new LinkedHashMap<>();
    configs.put(databaseId, config);
    writeConfigFile(localFile, configs);
  }

  /** Removes a database from the configuration files that have it. */
  private void removeDatabaseConfiguration(@NotNull String databaseId) throws IOException {
    File localFile = localConfigFile();
    // If no config path specified, skip persisting (in-memory only mode)
    if (localFile == null) {
      log.debug("Skipping database configuration persistence (in-memory only mode)");
      return;
    }

    boolean removed = false;
    for (File file : List.of(new File(databasesConfigPath), localFile)) {
      if (!file.isFile()) {
        continue;
      }
      Map<String, DatabaseConfig> configs = readConfigFile(file);
      if (configs.remove(databaseId) != null) {
        writeConfigFile(file, configs);
        removed = true;
      }
    }
    if (!removed) {
      log.warn("Database '{}' was not found in the configuration files", databaseId);
    } else {
      log.info("Removed database '{}' from the configuration", databaseId);
    }
  }

  private void close(@NotNull String databaseId, @NotNull DatabaseState state) {
    if (state.database != null) {
      try {
        state.database.close();
        log.info("Closed database '{}'", databaseId);
      } catch (Exception e) {
        log.warn("Error closing database '{}'", databaseId, e);
      }
      state.database = null;
    }
  }

  /**
   * Opens a database file by its path, without adding it to the configuration; only when the
   * server runs on the user's own machine. Its id follows from its path ({@link #fileId}), so the
   * same file always gets the same id, and opening a file that is already open, or configured,
   * gives it back. The file must exist and open, or nothing is added. Opened files are remembered
   * (in the order last opened) until they are unregistered, or too many others are opened.
   *
   * @param path the database file, absolute or relative to the server's home
   * @param readOnly whether to open it read-only
   * @return the database
   * @throws ResponseStatusException 403 if opening files isn't allowed
   * @throws IllegalArgumentException if there is no such file, or it can't be opened
   */
  public @NotNull DatabaseDto openFile(@NotNull String path, boolean readOnly) throws IOException {
    if (!openFilesAllowed) {
      throw new ResponseStatusException(
          HttpStatus.FORBIDDEN, "This server doesn't open database files by their path");
    }
    Path file;
    try {
      file = Path.of(appHome.resolve(path)).toRealPath();
    } catch (NoSuchFileException e) {
      throw new IllegalArgumentException("There is no file " + path);
    }
    if (!Files.isRegularFile(file)) {
      throw new IllegalArgumentException(path + " is not a file");
    }

    synchronized (databaseStates) {
      DatabaseState configured = configuredDatabaseAt(file);
      if (configured != null) {
        return configured.toDto();
      }
      String id = fileId(file);
      DatabaseState state = databaseStates.remove(id);
      if (state == null || state.config.isReadOnly() != readOnly) {
        if (state != null) close(id, state);
        String name = file.getFileName().toString();
        DatabaseConfig config = new DatabaseConfig(id, name, file.toString(), readOnly);
        state = new DatabaseState(config, DatabaseSource.FILE);
      }
      // Most recently opened first, after the configured databases
      putFirstOfFiles(id, state);
      try {
        getDatabase(id);
      } catch (IllegalStateException e) {
        databaseStates.remove(id);
        throw new IllegalArgumentException(
            "Can't open " + path + ": " + GlobalExceptionHandler.describe(e), e);
      }
      List<String> forgotten = trimOpenedFiles();
      forgotten.forEach(f -> log.info("Forgot the least recently opened file {}", f));
      saveRecentFiles();
      log.info("Opened the database file {} as '{}'", file, id);
      return state.toDto();
    }
  }

  /**
   * The id of a database file opened by its path: {@value #FILE_ID_PREFIX} followed by the first
   * 16 hex digits of the SHA-256 of its real path.
   */
  static @NotNull String fileId(@NotNull Path realPath) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(realPath.toString().getBytes(StandardCharsets.UTF_8));
      return FILE_ID_PREFIX + HexFormat.of().formatHex(hash, 0, 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private @Nullable DatabaseState configuredDatabaseAt(@NotNull Path realPath) {
    for (DatabaseState state : databaseStates.values()) {
      if (state.source == DatabaseSource.CONFIG && isSameFile(state.config.getPath(), realPath)) {
        return state;
      }
    }
    return null;
  }

  private static boolean isSameFile(@NotNull String path, @NotNull Path realPath) {
    try {
      return Path.of(path).toRealPath().equals(realPath);
    } catch (IOException e) {
      return false;
    }
  }

  /** Puts an opened file first among the opened files, which come after the configured ones. */
  private void putFirstOfFiles(@NotNull String id, @NotNull DatabaseState state) {
    List<Map.Entry<String, DatabaseState>> files = new ArrayList<>();
    databaseStates
        .entrySet()
        .removeIf(
            entry -> {
              if (entry.getValue().source != DatabaseSource.FILE) return false;
              files.add(Map.entry(entry.getKey(), entry.getValue()));
              return true;
            });
    databaseStates.put(id, state);
    files.forEach(entry -> databaseStates.put(entry.getKey(), entry.getValue()));
  }

  /** Forgets the least recently opened files beyond the most that are kept; their paths. */
  private List<String> trimOpenedFiles() {
    List<String> forgotten = new ArrayList<>();
    List<String> fileIds =
        databaseStates.entrySet().stream()
            .filter(entry -> entry.getValue().source == DatabaseSource.FILE)
            .map(Map.Entry::getKey)
            .toList();
    for (String id : fileIds.subList(Math.min(MAX_RECENT_FILES, fileIds.size()), fileIds.size())) {
      DatabaseState state = databaseStates.remove(id);
      close(id, state);
      forgotten.add(state.config.getPath());
    }
    return forgotten;
  }

  /** Forgets the file at a path if it was opened by its path, closing it. */
  private void forgetOpenedFile(@NotNull String path) throws IOException {
    Path realPath;
    try {
      realPath = Path.of(path).toRealPath();
    } catch (IOException e) {
      return;
    }
    synchronized (databaseStates) {
      String id = fileId(realPath);
      DatabaseState state = databaseStates.get(id);
      if (state != null && state.source == DatabaseSource.FILE) {
        close(id, state);
        databaseStates.remove(id);
        saveRecentFiles();
      }
    }
  }

  /** One opened file, as remembered in the recent files */
  record RecentFile(String path, boolean readOnly) {}

  private @Nullable File recentFilesFile() {
    if (recentFilesPath == null || recentFilesPath.isBlank()) {
      return null;
    }
    return new File(appHome.resolve(recentFilesPath));
  }

  private void initRecentFiles() {
    File file = recentFilesFile();
    if (!openFilesAllowed || file == null || !file.isFile()) {
      return;
    }
    try {
      List<RecentFile> recent =
          objectMapper.readValue(file, new TypeReference<List<RecentFile>>() {});
      for (RecentFile entry : recent) {
        Path path = Path.of(entry.path());
        String id = fileId(path);
        if (databaseStates.containsKey(id) || configuredDatabaseAt(path) != null) {
          continue;
        }
        DatabaseConfig config =
            new DatabaseConfig(id, path.getFileName().toString(), entry.path(), entry.readOnly());
        databaseStates.put(id, new DatabaseState(config, DatabaseSource.FILE));
      }
      log.info("Remembered {} opened database file(s) from {}", recent.size(), file);
    } catch (IOException e) {
      log.error("Failed to read the opened files from {}", file, e);
    }
  }

  private void saveRecentFiles() throws IOException {
    File file = recentFilesFile();
    if (file == null) {
      return;
    }
    List<RecentFile> recent;
    synchronized (databaseStates) {
      recent =
          databaseStates.values().stream()
              .filter(state -> state.source == DatabaseSource.FILE)
              .map(state -> new RecentFile(state.config.getPath(), state.config.isReadOnly()))
              .toList();
    }
    objectMapper.writerWithDefaultPrettyPrinter().writeValue(file, recent);
  }
}
