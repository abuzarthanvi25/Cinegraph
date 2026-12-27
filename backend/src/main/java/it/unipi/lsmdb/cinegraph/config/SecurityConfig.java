package it.unipi.lsmdb.cinegraph.config;

import com.mongodb.MongoException;
import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.service.TokenService;
import it.unipi.lsmdb.cinegraph.service.TokenService.TokenClaims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.bson.Document;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

// Configures stateless JWT security and role-based access control (Decision D-2, Option B / fix X-08):
// - Protected GET requests authorize using the signed JWT role claim without querying MongoDB,
//   keeping Neo4j read endpoints strictly single-database (AGENTS.md Hard Rule #3).
// - Protected write requests (POST, PUT, PATCH, DELETE) re-verify the account and live role on the
//   MongoDB primary, immediately blocking deleted users, demoted roles, and inactive historical accounts ("!").
// - Trade-off: read permissions can remain valid until the 15-minute JWT expires after deletion or demotion.
@Configuration // Marks this class as a source of Spring bean definitions
public class SecurityConfig {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String INACTIVE_PASSWORD_HASH = "!";

    // @Bean registers the BCrypt encoder so AccountService (Step 4c) can hash and verify passwords.
    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // Builds the HTTP security filter chain; tokens travel in the Authorization header (no cookies).
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            TokenService tokenService,
            UserRepository userRepository) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                // Stateless: Spring never creates HTTP sessions; every request carries its own Bearer token.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) ->
                                writeError(res, HttpServletResponse.SC_UNAUTHORIZED, "Authentication required"))
                        .accessDeniedHandler((req, res, ex) ->
                                writeError(res, HttpServletResponse.SC_FORBIDDEN, "Access denied")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/health",
                                "/api/movies", "/api/movies/**",
                                "/api/people", "/api/people/**").permitAll()
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/login",
                                "/api/auth/register").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/insights/**").hasAnyRole("ANALYST", "ADMIN")
                        .requestMatchers("/api/users/me", "/api/users/me/**").hasAnyRole("USER", "ANALYST", "ADMIN")
                        .requestMatchers("/api/**").denyAll()
                        .anyRequest().permitAll())
                .addFilterBefore(
                        new BearerFilter(tokenService, userRepository),
                        UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write(new Document("status", status).append("error", message).toJson());
    }

    // Runs once per protected /api/** request to validate the Bearer JWT and populate SecurityContextHolder.
    static class BearerFilter extends OncePerRequestFilter {

        private final TokenService tokenService;
        private final UserRepository userRepository;

        BearerFilter(TokenService tokenService, UserRepository userRepository) {
            this.tokenService = tokenService;
            this.userRepository = userRepository;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            String path = requestPath(request);
            if (!path.startsWith("/api/") || path.startsWith("/api/auth/")) {
                return true;
            }
            return HttpMethod.GET.matches(request.getMethod()) && isPublicGetPath(path);
        }

        // Fall back to requestURI when servletPath is empty (e.g. MockMvc or default-servlet routing).
        private static String requestPath(HttpServletRequest request) {
            String servletPath = request.getServletPath();
            if (servletPath != null && !servletPath.isEmpty()) {
                return servletPath;
            }
            String uri = request.getRequestURI();
            String context = request.getContextPath();
            if (context != null && !context.isEmpty() && uri.startsWith(context)) {
                return uri.substring(context.length());
            }
            return uri;
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request,
                HttpServletResponse response,
                FilterChain chain) throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (header == null || !header.startsWith(BEARER_PREFIX)) {
                chain.doFilter(request, response);
                return;
            }

            TokenClaims claims;
            try {
                claims = tokenService.verify(header.substring(BEARER_PREFIX.length()));
            } catch (RuntimeException invalid) {
                writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Invalid or expired token");
                return;
            }

            String effectiveRole;
            if (HttpMethod.GET.matches(request.getMethod())) {
                // Decision D-2 (Option B): trust signed JWT role claim on GET so reads stay single-DB.
                // Note: read access remains valid until the 15-minute token expires after deletion/demotion.
                effectiveRole = claims.role();
            } else {
                // Decision D-2 (Option B): re-check account status and live role in MongoDB on writes
                // (POST, PUT, PATCH, DELETE) so deleted, inactive ("!"), or demoted accounts cannot mutate data.
                Document user;
                try {
                    user = userRepository.findById(claims.userId());
                } catch (MongoException unavailable) {
                    writeError(
                            response,
                            HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                            "Authentication database unavailable");
                    return;
                }
                if (!isActiveAccount(user)) {
                    writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Invalid account");
                    return;
                }
                effectiveRole = user.getString("role");
            }

            var authority = new SimpleGrantedAuthority("ROLE_" + effectiveRole);
            var authentication = new UsernamePasswordAuthenticationToken(
                    claims.userId(), null, List.of(authority));
            SecurityContextHolder.getContext().setAuthentication(authentication);
            chain.doFilter(request, response);
        }

        private static boolean isPublicGetPath(String path) {
            return path.equals("/api/health")
                    || path.equals("/api/movies")
                    || path.startsWith("/api/movies/")
                    || path.equals("/api/people")
                    || path.startsWith("/api/people/");
        }

        private static boolean isActiveAccount(Document user) {
            if (user == null) {
                return false;
            }
            String passwordHash = user.getString("passwordHash");
            String role = user.getString("role");
            // Historical MovieLens accounts carry passwordHash="!" and must never authenticate.
            return passwordHash != null
                    && !passwordHash.isBlank()
                    && !INACTIVE_PASSWORD_HASH.equals(passwordHash)
                    && role != null
                    && TokenService.ALLOWED_ROLES.contains(role);
        }
    }
}
