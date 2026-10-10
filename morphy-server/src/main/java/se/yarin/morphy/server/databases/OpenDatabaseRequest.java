package se.yarin.morphy.server.databases;

/** A database file to open by its path, and whether to open it read-only (default: not). */
public record OpenDatabaseRequest(String path, Boolean readOnly) {}
