package se.yarin.morphy.server.auth;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * Who may do what. On the public server ({@code app.auth.enabled}, the public profile), only
 * those signed in may use the API, and it's read-only: the databases can be searched and read,
 * but nothing is changed, added or removed. The admins may also build and update the position
 * indexes, and use the debug endpoints. Signing in is with Google ({@link LoginHandlers}); from
 * then on the server goes by its own token ({@link AuthTokenFilter}). Every other server lets
 * every request through; the one on the user's machine has its own guard ({@code
 * LocalAccessFilter}).
 */
@Configuration
public class SecurityConfig {
  private static final String GOOGLE_LOGIN = "/oauth2/authorization/google";

  @Bean
  @ConditionalOnProperty("app.auth.enabled")
  SecurityFilterChain publicServer(
      HttpSecurity http,
      AuthTokens tokens,
      AllowedEmails allowed,
      @Value("${app.auth.web-app-url:/}") String webAppUrl)
      throws Exception {
    RequestMatcher api = request -> request.getRequestURI().startsWith("/api/");
    return http.cors(Customizer.withDefaults())
        // The token's cookie is SameSite=Lax, and every change is a JSON request, which another
        // site's page can't send without CORS letting it
        .csrf(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(
            rules ->
                rules
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    .requestMatchers("/api/health", "/api/server", "/api/auth/**")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/position-indexes/*/build",
                        "/api/position-indexes/*/update")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/databases/*/debug/**")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/**")
                    .authenticated()
                    // Read-only: no other request of the API
                    .requestMatchers("/api/**")
                    .denyAll()
                    .requestMatchers("/auth/token")
                    .authenticated()
                    .anyRequest()
                    .permitAll())
        .addFilterBefore(new AuthTokenFilter(tokens, allowed), BasicAuthenticationFilter.class)
        .oauth2Login(
            login ->
                login
                    .userInfoEndpoint(info -> info.oidcUserService(new AllowedOidcUserService(allowed)))
                    .successHandler(LoginHandlers.success(tokens, webAppUrl))
                    .failureHandler(LoginHandlers.failure(webAppUrl)))
        .exceptionHandling(
            errors ->
                errors
                    // The API answers 401 to those not signed in; a page sends them to sign in
                    .defaultAuthenticationEntryPointFor(
                        jsonError(HttpServletResponse.SC_UNAUTHORIZED, "Sign in to use this server"), api)
                    .defaultAuthenticationEntryPointFor(
                        new LoginUrlAuthenticationEntryPoint(GOOGLE_LOGIN), request -> true)
                    .accessDeniedHandler(
                        (request, response, e) ->
                            writeError(
                                response,
                                HttpServletResponse.SC_FORBIDDEN,
                                "This server doesn't allow that; it can only be searched and read")))
        .build();
  }

  @Bean
  @ConditionalOnProperty(name = "app.auth.enabled", havingValue = "false", matchIfMissing = true)
  SecurityFilterChain openServer(HttpSecurity http) throws Exception {
    return http.cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .headers(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(rules -> rules.anyRequest().permitAll())
        .build();
  }

  private static AuthenticationEntryPoint jsonError(int status, String message) {
    return (request, response, e) -> writeError(response, status, message);
  }

  private static void writeError(HttpServletResponse response, int status, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType("application/json");
    response.getWriter().write("{\"error\": \"" + message + "\"}");
  }
}
