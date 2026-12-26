package it.unipi.lsmdb.cinegraph.config;

import it.unipi.lsmdb.cinegraph.repository.mongo.UserRepository;
import it.unipi.lsmdb.cinegraph.service.TokenService;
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

@Configuration
public class SecurityConfig {
    @Bean public BCryptPasswordEncoder passwords() { return new BCryptPasswordEncoder(); }

    // Bearer tokens are sent explicitly in a header; no cookie-based authentication.
    @Bean public SecurityFilterChain security(HttpSecurity http,TokenService tokens,UserRepository users) throws Exception {
        return http.csrf(csrf->csrf.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .formLogin(f->f.disable()).httpBasic(b->b.disable())
            .exceptionHandling(e->e.authenticationEntryPoint((req,res,ex)->error(res,401,"Authentication required"))
                .accessDeniedHandler((req,res,ex)->error(res,403,"Access denied")))
            .authorizeHttpRequests(a->a
                .requestMatchers(HttpMethod.GET,"/api/health","/api/movies","/api/movies/**","/api/people","/api/people/**").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/auth/login","/api/auth/register").permitAll()
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/insights/**").hasAnyRole("ANALYST","ADMIN")
                .requestMatchers("/api/users/me","/api/users/me/**").hasAnyRole("USER","ANALYST","ADMIN")
                .requestMatchers("/api/**").denyAll().anyRequest().permitAll())
            .addFilterBefore(new BearerFilter(tokens,users),UsernamePasswordAuthenticationFilter.class).build();
    }
    private static void error(HttpServletResponse res,int status,String message) throws IOException {
        res.setStatus(status);res.setContentType("application/json");
        res.getWriter().write(new Document("status",status).append("error",message).toJson());
    }
    private static class BearerFilter extends OncePerRequestFilter {
        private final TokenService tokens;
        private final UserRepository users;
        BearerFilter(TokenService tokens,UserRepository users) { this.tokens=tokens;this.users=users; }
        @Override protected boolean shouldNotFilter(HttpServletRequest request) {
            String path=request.getServletPath();
            return !path.startsWith("/api/")||path.startsWith("/api/auth/")||
                ("GET".equals(request.getMethod())&&(path.equals("/api/health")||path.startsWith("/api/movies")||path.startsWith("/api/people")));
        }
        @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
            String header=request.getHeader("Authorization");
            if(header!=null&&header.startsWith("Bearer ")) {
                String id;
                try { id=tokens.subject(header.substring(7)); }
                catch(RuntimeException invalid) { error(response,401,"Invalid or expired token");return; }
                Document user;
                try { user=users.findById(id); }
                catch(com.mongodb.MongoException unavailable) { error(response,503,"Authentication database unavailable");return; }
                if(user==null||"!".equals(user.getString("passwordHash"))||!List.of("USER","ANALYST","ADMIN").contains(user.getString("role"))) {
                    error(response,401,"Invalid account");return;
                }
                // Read current roles from the primary: deleted accounts and demoted users lose access immediately.
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(id,null,List.of(new SimpleGrantedAuthority("ROLE_"+user.getString("role")))));
            }
            chain.doFilter(request,response);
        }
    }
}
