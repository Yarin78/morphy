package se.yarin.morphy.server;

/** Exception thrown when errors occur in the Morphy service layer. */
public class MorphyServerException extends RuntimeException {
  public MorphyServerException(String message) {
    super(message);
  }

  public MorphyServerException(String message, Throwable cause) {
    super(message, cause);
  }
}
