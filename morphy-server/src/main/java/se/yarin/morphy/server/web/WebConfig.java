package se.yarin.morphy.server.web;

import java.util.List;
import java.util.Optional;
import org.jetbrains.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import se.yarin.morphy.server.local.PairedSites;

/**
 * The web side of the server besides the API: which other sites' pages may call the API, and the
 * test pages of the web app, served at their names as well as at their .html files, as the
 * development server does. The web app itself is served from {@code static/} when the jar was
 * built with it (the {@code with-ui} Maven profile).
 *
 * <p>The sites that may call the API are those of {@code app.cors.allowed-origins}, and, on the
 * user's machine, those the user paired the server with ({@link PairedSites}), which change while
 * it runs. Spring Security applies it ({@code cors()}), preflights included.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {
  private final List<String> allowedOrigins;
  private final @Nullable PairedSites pairedSites;

  public WebConfig(
      @Value("${app.cors.allowed-origins:}") List<String> allowedOrigins,
      Optional<PairedSites> pairedSites) {
    this.allowedOrigins = allowedOrigins.stream().filter(origin -> !origin.isBlank()).toList();
    this.pairedSites = pairedSites.orElse(null);
  }

  @Bean
  public CorsConfigurationSource corsConfigurationSource() {
    CorsConfiguration api =
        new CorsConfiguration() {
          @Override
          public @Nullable String checkOrigin(@Nullable String origin) {
            boolean allowed =
                origin != null
                    && (allowedOrigins.contains(origin)
                        || (pairedSites != null && pairedSites.contains(origin)));
            return allowed ? origin : null;
          }
        };
    api.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
    api.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-Id", "X-Session-Id"));
    api.setExposedHeaders(List.of("X-Request-Id"));
    // A public site's page calling the server on the user's machine (Chrome's Private Network
    // Access asks first)
    api.setAllowPrivateNetwork(true);
    // Whether a server is up is no secret: any page may ask, as the public site's web app does to
    // find the server on the user's machine before pairing with it
    CorsConfiguration health = new CorsConfiguration();
    health.addAllowedOriginPattern("*");
    health.setAllowedMethods(List.of("GET"));
    health.setAllowPrivateNetwork(true);
    return request -> {
      String path = request.getRequestURI();
      return path.equals("/api/health") ? health : path.startsWith("/api/") ? api : null;
    };
  }

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    registry.addViewController("/search-tester").setViewName("forward:/search-tester.html");
    registry.addViewController("/board-tester").setViewName("forward:/board-tester.html");
  }
}
