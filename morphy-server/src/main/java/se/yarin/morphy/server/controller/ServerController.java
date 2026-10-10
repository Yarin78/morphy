package se.yarin.morphy.server.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Which server this is, for the web app, which can use several: its id, which the app qualifies
 * the ids of the server's databases and position indexes with ({@code local/my-games}), and a
 * name to show. A server on the user's machine is {@code local}; the public one is {@code
 * morphy}.
 */
@RestController
@RequestMapping("/api")
public class ServerController {

  /** The answer to {@code GET /api/server} */
  public record ServerInfo(String id, String name) {}

  private final ServerInfo info;

  public ServerController(
      @Value("${app.server.id:morphy}") String id, @Value("${app.server.name:Morphy}") String name) {
    this.info = new ServerInfo(id, name);
  }

  @GetMapping("/server")
  public ServerInfo server() {
    return info;
  }
}
