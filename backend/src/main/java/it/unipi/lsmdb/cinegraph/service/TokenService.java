package it.unipi.lsmdb.cinegraph.service;

import org.bson.Document;
import org.bson.json.JsonParseException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

// Issues and verifies short-lived HS256 JWTs using the standard JDK HMAC-SHA256 implementation.
// Tokens carry user ID ("sub"), role ("role"), and expiry ("exp", default 15 minutes per decision D-2).
@Service // Marks this class as a Spring-managed service bean
public class TokenService {

    public static final Set<String> ALLOWED_ROLES = Set.of("USER", "ANALYST", "ADMIN");
    public static final long DEFAULT_EXPIRATION_SECONDS = 900L; // 15 minutes

    private static final int MIN_SECRET_BYTES = 32;
    private static final int MAX_TOKEN_LENGTH = 4096;
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String HEADER = encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");

    // Verified identity claims extracted from a valid JWT.
    public record TokenClaims(String userId, String role) {
    }

    private final byte[] signingKey;
    private final long expirationSeconds;

    // @Value injects properties from application*.yml / environment variables.
    @Autowired
    public TokenService(
            @Value("${cinegraph.jwt.secret:}") String secret,
            @Value("${cinegraph.jwt.expiration-seconds:900}") long expirationSeconds) {
        if (expirationSeconds <= 0) {
            throw new IllegalArgumentException("JWT expiration must be positive");
        }
        this.expirationSeconds = expirationSeconds;
        this.signingKey = resolveKey(secret);
    }

    public TokenService(String secret) {
        this(secret, DEFAULT_EXPIRATION_SECONDS);
    }

    // Creates a signed JWT containing user ID, role, and expiry timestamp.
    public String issue(String userId, String role) {
        return issue(userId, role, Instant.now());
    }

    // Package-private overload so unit tests can issue tokens at a deterministic timestamp.
    String issue(String userId, String role, Instant issuedAt) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("User ID is required to issue a token");
        }
        if (role == null || !ALLOWED_ROLES.contains(role)) {
            throw new IllegalArgumentException("Unsupported role for token: " + role);
        }

        long expiresAt = issuedAt.plusSeconds(expirationSeconds).getEpochSecond();
        Document payload = new Document("sub", userId)
                .append("role", role)
                .append("exp", expiresAt);
        String body = HEADER + "." + encode(payload.toJson());
        String signature = ENCODER.encodeToString(sign(body));
        return body + "." + signature;
    }

    // Verifies signature, header, expiry, subject, and role; throws IllegalArgumentException on any failure.
    public TokenClaims verify(String token) {
        return verify(token, Instant.now());
    }

    // Package-private overload so unit tests can verify expiry deterministically without sleeping.
    TokenClaims verify(String token, Instant now) {
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new IllegalArgumentException("Invalid token");
        }

        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !HEADER.equals(parts[0])) {
            throw new IllegalArgumentException("Invalid token");
        }

        byte[] expectedSignature = ENCODER.encodeToString(sign(parts[0] + "." + parts[1]))
                .getBytes(StandardCharsets.US_ASCII);
        byte[] providedSignature = parts[2].getBytes(StandardCharsets.US_ASCII);
        // Constant-time comparison prevents timing attacks and rejects non-canonical Base64 padding bits.
        if (!MessageDigest.isEqual(expectedSignature, providedSignature)) {
            throw new IllegalArgumentException("Invalid token");
        }

        Document payload = parsePayload(parts[1]);
        Object expValue = payload.get("exp");
        if (!(expValue instanceof Number expiration) || expiration.longValue() <= now.getEpochSecond()) {
            throw new IllegalArgumentException("Expired or invalid token");
        }

        String userId = payload.get("sub") instanceof String s ? s : null;
        String role = payload.get("role") instanceof String r ? r : null;
        if (userId == null || userId.isBlank() || role == null || !ALLOWED_ROLES.contains(role)) {
            throw new IllegalArgumentException("Invalid token claims");
        }
        return new TokenClaims(userId, role);
    }

    private static byte[] resolveKey(String secret) {
        if (secret == null || secret.isBlank()) {
            // Dev convenience: generate an ephemeral random key (sessions expire on backend restart).
            byte[] generated = new byte[MIN_SECRET_BYTES];
            new SecureRandom().nextBytes(generated);
            return generated;
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT_SECRET needs at least 32 bytes");
        }
        return bytes;
    }

    private static String encode(String value) {
        return ENCODER.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] decodeUrlSafe(String encoded) {
        try {
            return DECODER.decode(encoded);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Malformed token encoding", ex);
        }
    }

    private static Document parsePayload(String encodedPayload) {
        try {
            String json = new String(decodeUrlSafe(encodedPayload), StandardCharsets.UTF_8);
            return Document.parse(json);
        } catch (JsonParseException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Malformed token payload", ex);
        }
    }

    private byte[] sign(String input) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALGORITHM));
            return mac.doFinal(input.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Unable to compute JWT signature", ex);
        }
    }
}
