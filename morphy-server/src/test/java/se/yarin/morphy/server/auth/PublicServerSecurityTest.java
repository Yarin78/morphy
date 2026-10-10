package se.yarin.morphy.server.auth;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** The public server: only allowed users signed in may use the API, and only to read. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PublicServerSecurityTest {
  private static final String USER = "user@example.com";
  private static final String ADMIN = "admin@example.com";

  private static final Path ALLOWED;

  static {
    try {
      ALLOWED = Files.createTempFile("allowed-emails", ".json");
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("app.auth.enabled", () -> "true");
    registry.add("app.auth.allowed-emails", ALLOWED::toString);
    registry.add("app.auth.admins", () -> ADMIN);
    registry.add("app.auth.token-secret", () -> "a-test-secret-that-is-long-enough-for-hs256");
    registry.add("spring.security.oauth2.client.registration.google.client-id", () -> "test-client");
    registry.add("spring.security.oauth2.client.registration.google.client-secret", () -> "test-secret");
    registry.add("spring.security.oauth2.client.registration.google.scope", () -> "openid,email,profile");
  }

  @Autowired MockMvc mvc;
  @Autowired AuthTokens tokens;

  @BeforeEach
  void allow() throws IOException {
    writeAllowed("[\"" + USER + "\", \"" + ADMIN + "\"]");
  }

  private static void writeAllowed(String json) throws IOException {
    Files.writeString(ALLOWED, json);
    // A new modification time, so the change is seen even within the same second
    Files.setLastModifiedTime(ALLOWED, FileTime.from(Instant.now().plusNanos(System.nanoTime() % 1000)));
  }

  private String bearer(String email) {
    return "Bearer " + tokens.issue(new AuthTokens.User(email, null));
  }

  @Test
  void theHealthCheckAndTheServersIdNeedNoSignIn() throws Exception {
    mvc.perform(get("/api/health")).andExpect(status().isOk());
    mvc.perform(get("/api/server")).andExpect(status().isOk()).andExpect(jsonPath("$.id").value("morphy"));
  }

  @Test
  void theApiWantsASignIn() throws Exception {
    mvc.perform(get("/api/databases"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("Sign in to use this server"));
    mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
  }

  @Test
  void aTokenSignsIn() throws Exception {
    mvc.perform(get("/api/databases").header("Authorization", bearer(USER))).andExpect(status().isOk());
    mvc.perform(get("/api/databases").cookie(new Cookie(AuthTokenFilter.COOKIE, tokens.issue(new AuthTokens.User(USER, "U")))))
        .andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization", bearer(USER)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value(USER))
        .andExpect(jsonPath("$.admin").value(false));
  }

  @Test
  void aWrongTokenDoesNot() throws Exception {
    String token = tokens.issue(new AuthTokens.User(USER, null));
    String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");
    mvc.perform(get("/api/databases").header("Authorization", "Bearer " + tampered))
        .andExpect(status().isUnauthorized());
    AuthTokens other = new AuthTokens("another-secret-that-is-long-enough-for-hs256", "morphy");
    mvc.perform(get("/api/databases").header("Authorization", "Bearer " + other.issue(new AuthTokens.User(USER, null))))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void someoneTakenOffTheListIsLockedOut() throws Exception {
    String auth = bearer(USER);
    mvc.perform(get("/api/databases").header("Authorization", auth)).andExpect(status().isOk());
    writeAllowed("[\"" + ADMIN + "\"]");
    mvc.perform(get("/api/databases").header("Authorization", auth)).andExpect(status().isUnauthorized());
  }

  @Test
  void theServerIsReadOnly() throws Exception {
    mvc.perform(
            post("/api/databases/x/games")
                .header("Authorization", bearer(ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error").value(containsString("only be searched and read")));
    mvc.perform(
            post("/api/databases/open")
                .header("Authorization", bearer(ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\": \"/etc/passwd\"}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void onlyAdminsBuildIndexesAndDebug() throws Exception {
    mvc.perform(post("/api/position-indexes/none/build").header("Authorization", bearer(USER)))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/databases/x/debug/games/search").header("Authorization", bearer(USER)))
        .andExpect(status().isForbidden());
    // Let through: there's no such index
    mvc.perform(post("/api/position-indexes/none/build").header("Authorization", bearer(ADMIN)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aTokenIsHandedToAPageOnTheUsersMachine() throws Exception {
    String location =
        mvc.perform(
                get("/auth/token")
                    .param("return", "http://127.0.0.1:47470/")
                    .header("Authorization", bearer(USER)))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", startsWith("http://127.0.0.1:47470/#morphy-token=")))
            .andReturn()
            .getResponse()
            .getHeader("Location");
    assertNotNull(location);
    String fragment = location.substring(location.indexOf('#') + 1);
    String token = fragment.substring("morphy-token=".length(), fragment.indexOf('&'));
    assertEquals(USER, tokens.verify(token).email());
    String server = URLDecoder.decode(fragment.substring(fragment.indexOf("morphy-server=") + 14), StandardCharsets.UTF_8);
    assertEquals("http://localhost", server);
  }

  @Test
  void aTokenIsNotHandedToAnotherSite() throws Exception {
    mvc.perform(get("/auth/token").param("return", "https://evil.example.com/").header("Authorization", bearer(USER)))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/auth/token").param("return", "http://127.0.0.1:47470/#x").header("Authorization", bearer(USER)))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aTokenNeedsASignInFirst() throws Exception {
    mvc.perform(get("/auth/token").param("return", "http://127.0.0.1:47470/"))
        .andExpect(status().isFound())
        .andExpect(header().string("Location", containsString("/oauth2/authorization/google")));
  }

  @Test
  void signingOutForgetsTheCookie() throws Exception {
    mvc.perform(post("/api/auth/logout"))
        .andExpect(status().isNoContent())
        .andExpect(header().string("Set-Cookie", containsString(AuthTokenFilter.COOKIE + "=;")))
        .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));
  }
}
