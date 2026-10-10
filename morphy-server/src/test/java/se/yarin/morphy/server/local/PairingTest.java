package se.yarin.morphy.server.local;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.cors.CorsConfiguration;
import se.yarin.morphy.server.web.WebConfig;

/** Pairing a site's web app with the server on the user's machine. */
class PairingTest {
  private static final String TOKEN = "secret-token";
  private static final String HOST = "127.0.0.1:80";
  private static final String SITE = "https://morphy.example.com";

  @TempDir Path home;

  private AppHome appHome;
  private PairedSites paired;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    appHome = new AppHome(home.toString());
    paired = new PairedSites(appHome);
    LocalAccess access = new LocalAccess(appHome, TOKEN);
    mvc =
        MockMvcBuilders.standaloneSetup(new PairingController(access, paired))
            .addFilters(new LocalAccessFilter(access))
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    appHome.release();
  }

  /** Asks to pair, as the site's web app does; the nonce of the page. */
  private String ask() throws Exception {
    String page =
        mvc.perform(get("/pair").header("Host", HOST).param("origin", SITE).param("return", SITE + "/"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Frame-Options", "DENY"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertTrue(page.contains(SITE + "</span> wants to use the databases"), page);
    Matcher nonce = Pattern.compile("name=\"nonce\" value=\"([^\"]+)\"").matcher(page);
    assertTrue(nonce.find());
    return nonce.group(1);
  }

  @Test
  void allowingPairsTheSiteAndHandsItTheToken() throws Exception {
    String nonce = ask();
    mvc.perform(post("/pair").header("Host", HOST).param("nonce", nonce).param("decision", "allow"))
        .andExpect(status().isFound())
        .andExpect(
            redirectedUrl(SITE + "/#morphy-token=" + TOKEN + "&morphy-server=http%3A%2F%2F127.0.0.1%3A80"));
    assertTrue(paired.contains(SITE));
    // Kept across restarts
    assertEquals(List.of(SITE), new PairedSites(appHome).list());
  }

  @Test
  void cancellingDoesNot() throws Exception {
    String nonce = ask();
    mvc.perform(post("/pair").header("Host", HOST).param("nonce", nonce).param("decision", "deny"))
        .andExpect(redirectedUrl(SITE + "/"));
    assertFalse(paired.contains(SITE));
  }

  @Test
  void aNonceIsGoodOnce() throws Exception {
    String nonce = ask();
    mvc.perform(post("/pair").header("Host", HOST).param("nonce", nonce).param("decision", "allow"))
        .andExpect(status().isFound());
    mvc.perform(post("/pair").header("Host", HOST).param("nonce", nonce).param("decision", "allow"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/pair").header("Host", HOST).param("nonce", "made-up").param("decision", "allow"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void onlyASitesOwnPageIsGoneBackTo() throws Exception {
    mvc.perform(get("/pair").header("Host", HOST).param("origin", SITE).param("return", "https://evil.example.com/"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/pair").header("Host", HOST).param("origin", SITE).param("return", SITE + ".evil.com/"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/pair").header("Host", HOST).param("origin", "http://example.com").param("return", "http://example.com/"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/pair").header("Host", HOST).param("origin", SITE + "/path").param("return", SITE + "/path/"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aDevelopmentServerOnTheMachineMayPair() {
    assertTrue(PairingController.isSiteOrigin("http://localhost:5173"));
    assertFalse(PairingController.isSiteOrigin("http://example.com"));
  }

  @Test
  void thePairedSitesNeedTheToken() throws Exception {
    paired.add(SITE);
    mvc.perform(get("/api/paired-sites").header("Host", HOST)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/paired-sites").header("Host", HOST).header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString(SITE)));
    mvc.perform(delete("/api/paired-sites").header("Host", HOST).header("Authorization", "Bearer " + TOKEN).param("origin", SITE))
        .andExpect(status().isNoContent());
    assertFalse(paired.contains(SITE));
  }

  @Test
  void aPairedSitesPagesMayCallTheApi() {
    CorsConfiguration cors =
        new WebConfig(List.of("https://configured.example.com"), Optional.of(paired))
            .corsConfigurationSource()
            .getCorsConfiguration(new MockHttpServletRequest("GET", "/api/databases"));
    assertEquals("https://configured.example.com", cors.checkOrigin("https://configured.example.com"));
    assertNull(cors.checkOrigin(SITE));
    paired.add(SITE);
    assertEquals(SITE, cors.checkOrigin(SITE));
    assertNull(cors.checkOrigin("https://evil.example.com"));
  }

  @Test
  void anyPageMayAskWhetherTheServerIsUp() {
    CorsConfiguration cors =
        new WebConfig(List.of(), Optional.of(paired))
            .corsConfigurationSource()
            .getCorsConfiguration(new MockHttpServletRequest("GET", "/api/health"));
    assertEquals("https://anywhere.example.com", cors.checkOrigin("https://anywhere.example.com"));
  }
}
