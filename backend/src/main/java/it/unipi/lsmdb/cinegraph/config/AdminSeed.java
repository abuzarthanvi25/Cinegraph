package it.unipi.lsmdb.cinegraph.config;

import it.unipi.lsmdb.cinegraph.dto.AccountDtos.Credentials;
import it.unipi.lsmdb.cinegraph.service.AccountService;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

// Startup configuration for production JWT secret validation and optional admin account seeding.
// Preserves AccountService as-is while implementing fix X-11 (skipping with a warning when the
// configured admin username already belongs to a non-admin account instead of crashing startup).
@Configuration // Marks this class as a source of Spring bean definitions
public class AdminSeed {

    private static final Logger log = LoggerFactory.getLogger(AdminSeed.class);
    private static final int MIN_JWT_SECRET_BYTES = 32;

    // @Profile("prod") activates this guard only under the production profile.
    // Validating inside the @Bean factory method runs during Spring context initialization,
    // rejecting missing, blank, or weak JWT secrets before the HTTP server starts serving traffic.
    @Bean
    @Profile("prod")
    public ApplicationRunner verifyProductionSecret(
            @Value("${cinegraph.jwt.secret:${JWT_SECRET:}}") String secret) {
        validateProductionSecret(secret);
        return args -> {};
    }

    // @Bean registers an ApplicationRunner that optionally seeds the initial ADMIN account on startup.
    @Bean
    public ApplicationRunner seedAdmin(
            AccountService accounts,
            @Value("${cinegraph.admin.username:}") String username,
            @Value("${cinegraph.admin.password:}") String password) {
        return args -> runSeed(accounts, username, password);
    }

    // Package-private helpers allow direct unit testing alongside Spring context tests.
    static void validateProductionSecret(String secret) {
        if (secret == null
                || secret.isBlank()
                || secret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
            throw new IllegalStateException(
                    "Production JWT_SECRET must be set and contain at least 32 UTF-8 bytes");
        }
    }

    static void runSeed(AccountService accounts, String username, String password) {
        boolean blankUsername = username == null || username.isBlank();
        boolean blankPassword = password == null || password.isBlank();
        if (blankUsername && blankPassword) {
            return;
        }
        if (blankUsername || blankPassword) {
            throw new IllegalStateException(
                    "Both ADMIN_USERNAME and ADMIN_PASSWORD must be set to seed an admin account");
        }

        try {
            accounts.seedAdmin(new Credentials(username, password));
        } catch (ResponseStatusException ex) {
            // Fix X-11: if the configured username already belongs to a non-admin account,
            // never promote or overwrite it and never block application startup.
            if (ex.getStatusCode().value() == HttpStatus.CONFLICT.value()) {
                log.warn(
                        "Admin seed skipped: username '{}' is already in use by a non-admin account",
                        username);
                return;
            }
            throw ex;
        }
    }
}
