package se.yarin.morphy.server.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Signs a request in by its token ({@link AuthTokens}): the bearer token, else the cookie the
 * server sets after a Google sign-in. The user must still be allowed in ({@link AllowedEmails}),
 * so taking someone off the list locks them out at once. Without a good token the request goes on
 * unsigned, and the security rules decide what it may do. Part of the public server's security
 * filter chain, not a filter of its own.
 */
public class AuthTokenFilter extends OncePerRequestFilter {
  public static final String COOKIE = "morphy_auth";

  private final AuthTokens tokens;
  private final AllowedEmails allowed;

  public AuthTokenFilter(AuthTokens tokens, AllowedEmails allowed) {
    this.tokens = tokens;
    this.allowed = allowed;
  }

  @Override
  protected void doFilterInternal(
      @NotNull HttpServletRequest request,
      @NotNull HttpServletResponse response,
      @NotNull FilterChain chain)
      throws ServletException, IOException {
    AuthTokens.User user = tokens.verify(bearerToken(request));
    if (user == null) user = tokens.verify(cookieToken(request));
    if (user != null && allowed.isAllowed(user.email())) {
      List<GrantedAuthority> roles = new ArrayList<>(List.of(new SimpleGrantedAuthority("ROLE_USER")));
      if (allowed.isAdmin(user.email())) roles.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
      var authentication = new UsernamePasswordAuthenticationToken(user, null, roles);
      SecurityContextHolder.getContext().setAuthentication(authentication);
    }
    chain.doFilter(request, response);
  }

  private static @Nullable String bearerToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    return header != null && header.startsWith("Bearer ") ? header.substring(7).trim() : null;
  }

  private static @Nullable String cookieToken(HttpServletRequest request) {
    if (request.getCookies() == null) return null;
    for (Cookie cookie : request.getCookies()) {
      if (cookie.getName().equals(COOKIE)) return cookie.getValue();
    }
    return null;
  }
}
