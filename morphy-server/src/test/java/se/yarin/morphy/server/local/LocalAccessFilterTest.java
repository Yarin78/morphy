package se.yarin.morphy.server.local;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import se.yarin.morphy.server.controller.HealthController;

class LocalAccessFilterTest {
  private static final String TOKEN = "secret-token";
  // MockMvc's requests arrive on port 80
  private static final String HOST = "127.0.0.1:80";

  @RestController
  static class PagesController {
    @GetMapping("/api/things")
    String things() {
      return "[]";
    }

    @GetMapping("/page")
    String page() {
      return "<html></html>";
    }
  }

  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    LocalAccess access = new LocalAccess(new AppHome(""), TOKEN);
    mvc =
        MockMvcBuilders.standaloneSetup(new HealthController(), new PagesController())
            .addFilters(new LocalAccessFilter(access))
            .build();
  }

  private static MockHttpServletRequestBuilder request(String url) {
    return get(url).header("Host", HOST);
  }

  @Test
  void aRequestWithoutTheTokenIsRefused() throws Exception {
    mvc.perform(request("/api/things")).andExpect(status().isUnauthorized());
    mvc.perform(request("/page")).andExpect(status().isUnauthorized());
    mvc.perform(request("/api/things").header("Authorization", "Bearer wrong"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theHealthCheckNeedsNoToken() throws Exception {
    mvc.perform(request("/api/health")).andExpect(status().isOk());
  }

  @Test
  void aBearerTokenGivesAccess() throws Exception {
    mvc.perform(request("/api/things").header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isOk());
  }

  @Test
  void theTokenInAPagesUrlSetsTheCookie() throws Exception {
    mvc.perform(request("/page?token=" + TOKEN + "&x=1"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("/page?x=1"))
        .andExpect(header().string("Set-Cookie", containsString("morphy_token_80=" + TOKEN)))
        .andExpect(header().string("Set-Cookie", containsString("HttpOnly")));

    mvc.perform(request("/api/things").cookie(new Cookie("morphy_token_80", TOKEN)))
        .andExpect(status().isOk());
  }

  @Test
  void theTokenInAnApiUrlIsNotAccepted() throws Exception {
    mvc.perform(request("/api/things?token=" + TOKEN)).andExpect(status().isUnauthorized());
  }

  @Test
  void anotherServersCookieIsNotAccepted() throws Exception {
    mvc.perform(request("/api/things").cookie(new Cookie("morphy_token_8080", TOKEN)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anotherHostIsRefused() throws Exception {
    mvc.perform(
            get("/api/health")
                .header("Host", "evil.example.com:80")
                .header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/health").header("Host", "127.0.0.1:8080"))
        .andExpect(status().isForbidden());
  }
}
