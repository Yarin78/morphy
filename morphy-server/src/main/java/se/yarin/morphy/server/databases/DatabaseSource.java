package se.yarin.morphy.server.databases;

import com.fasterxml.jackson.annotation.JsonValue;

/** Where a database the server serves comes from. */
public enum DatabaseSource {
  /** The server's configuration, {@code databases.json} */
  CONFIG,
  /** A database file the user opened by its path */
  FILE;

  @JsonValue
  public String json() {
    return name().toLowerCase();
  }
}
