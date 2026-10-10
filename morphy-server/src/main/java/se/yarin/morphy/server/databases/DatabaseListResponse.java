package se.yarin.morphy.server.databases;

import java.util.List;

/**
 * The databases a server serves, and whether it opens database files by their path (only one
 * running on the user's machine does).
 */
public record DatabaseListResponse(List<DatabaseResponse> databases, boolean canOpenFiles) {}
