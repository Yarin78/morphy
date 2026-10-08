package se.yarin.morphy.server.web;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The web side of the server besides the API: which other sites' pages may call the API ({@code
 * app.cors.allowed-origins}), and the test pages of the web app, served at their names as well as
 * at their .html files, as the development server does. The web app itself is served from {@code
 * static/} when the jar was built with it (the {@code with-ui} Maven profile).
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {
  private final List<String> allowedOrigins;

  public WebConfig(@Value("${app.cors.allowed-origins:}") List<String> allowedOrigins) {
    this.allowedOrigins = allowedOrigins.stream().filter(origin -> !origin.isBlank()).toList();
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    if (allowedOrigins.isEmpty()) {
      return;
    }
    registry
        .addMapping("/api/**")
        .allowedOrigins(allowedOrigins.toArray(String[]::new))
        .allowedMethods("GET", "POST", "PUT", "DELETE")
        .allowedHeaders("Authorization", "Content-Type", "X-Request-Id", "X-Session-Id")
        .exposedHeaders("X-Request-Id");
  }

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    registry.addViewController("/search-tester").setViewName("forward:/search-tester.html");
    registry.addViewController("/board-tester").setViewName("forward:/board-tester.html");
  }
}
