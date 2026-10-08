package se.yarin.morphy.server.databases;

import org.jetbrains.annotations.NotNull;

public record DatabaseDto(
    @NotNull String id,
    @NotNull String displayName,
    @NotNull String path,
    boolean readOnly,
    @NotNull DatabaseSource source) {}
