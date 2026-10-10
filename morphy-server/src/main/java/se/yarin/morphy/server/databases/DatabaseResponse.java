package se.yarin.morphy.server.databases;

/**
 * A database the server serves; a read-only one can be searched but not changed. Its source tells
 * whether it is one of the configured databases or a file opened by its path.
 */
public record DatabaseResponse(
    String id, String displayName, String path, boolean readOnly, DatabaseSource source) {

  static DatabaseResponse of(DatabaseDto dto) {
    return new DatabaseResponse(
        dto.id(), dto.displayName(), dto.path(), dto.readOnly(), dto.source());
  }
}
