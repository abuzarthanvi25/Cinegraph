package it.unipi.lsmdb.cinegraph.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TokenServiceTests {

    private static final String TEST_SECRET = "test-secret-with-at-least-thirty-two-bytes!";
    private static final Instant FIXED_TIME = Instant.parse("2026-12-27T12:00:00Z");

    @Test
    void issuesAndVerifiesTokensWithRoleAndFifteenMinuteLifetime() {
        var tokens = new TokenService(TEST_SECRET);

        for (String role : TokenService.ALLOWED_ROLES) {
            String jwt = tokens.issue("user-123", role, FIXED_TIME);
            TokenService.TokenClaims claims = tokens.verify(jwt, FIXED_TIME.plusSeconds(899));
            assertEquals("user-123", claims.userId());
            assertEquals(role, claims.role());
        }
    }

    @Test
    void rejectsExpiredTokenAtAndAfterFifteenMinutes() {
        var tokens = new TokenService(TEST_SECRET);
        String jwt = tokens.issue("user-123", "USER", FIXED_TIME);

        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(jwt, FIXED_TIME.plusSeconds(900)));
        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(jwt, FIXED_TIME.plusSeconds(901)));
    }

    @Test
    void rejectsTamperedPayloadOrSignatureOrHeader() {
        var tokens = new TokenService(TEST_SECRET);
        String jwt = tokens.issue("user-123", "USER", FIXED_TIME);
        String[] parts = jwt.split("\\.");

        // Attempt to escalate role from USER to ADMIN without valid signature
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"user-123\",\"role\":\"ADMIN\",\"exp\":1900000000}".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(parts[0] + "." + forgedPayload + "." + parts[2], FIXED_TIME));

        // Attempt alg=none header substitution
        String noneHeader = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(noneHeader + "." + parts[1] + "." + parts[2], FIXED_TIME));

        // Tampered signature (first character and trailing character)
        String flippedStart = (parts[2].startsWith("A") ? "B" : "A") + parts[2].substring(1);
        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(parts[0] + "." + parts[1] + "." + flippedStart, FIXED_TIME));

        String flippedEnd = parts[2].substring(0, parts[2].length() - 1)
                + (parts[2].endsWith("A") ? "B" : "A");
        assertThrows(IllegalArgumentException.class,
                () -> tokens.verify(parts[0] + "." + parts[1] + "." + flippedEnd, FIXED_TIME));

        // Token signed with a different secret
        var otherService = new TokenService("another-secret-with-more-than-thirty-two-bytes!");
        assertThrows(IllegalArgumentException.class,
                () -> otherService.verify(jwt, FIXED_TIME));
    }

    @Test
    void rejectsMalformedTokensAndInvalidClaims() {
        var tokens = new TokenService(TEST_SECRET);

        assertThrows(IllegalArgumentException.class, () -> tokens.verify(null, FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify("   ", FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify("only.two", FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify("a.b.c", FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify("x".repeat(4097), FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.verify("$$$.***.!!!", FIXED_TIME));

        assertThrows(IllegalArgumentException.class, () -> tokens.issue("", "USER", FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.issue("user-1", "SUPERADMIN", FIXED_TIME));
        assertThrows(IllegalArgumentException.class, () -> tokens.issue("user-1", null, FIXED_TIME));
    }

    @Test
    void validatesSecretLengthAndAllowsDevEphemeralKey() {
        assertThrows(IllegalArgumentException.class, () -> new TokenService("too-short"));
        assertThrows(IllegalArgumentException.class, () -> new TokenService(TEST_SECRET, 0));

        var devTokens = new TokenService("");
        String jwt = devTokens.issue("dev-user", "ANALYST");
        assertNotNull(jwt);
        assertEquals("ANALYST", devTokens.verify(jwt).role());
    }
}
