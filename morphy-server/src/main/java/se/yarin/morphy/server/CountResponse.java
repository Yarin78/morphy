package se.yarin.morphy.server;

/** Response with the number of items of some kind, e.g. games or players, in a database. */
public record CountResponse(long count) {}
