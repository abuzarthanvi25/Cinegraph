package it.unipi.lsmdb.cinegraph.service;

import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

@Service
public class TokenService {
    private static final Base64.Encoder ENCODER=Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER=Base64.getUrlDecoder();
    private static final String HEADER=encode("{\"alg\":\"HS256\",\"typ\":\"JWT\"}");
    private final byte[] key;
    public TokenService(@Value("${cinegraph.jwt.secret:}") String secret) {
        if(secret.isBlank()) {
            key=new byte[32]; new SecureRandom().nextBytes(key); // dev: sessions expire on restart
        } else {
            key=secret.getBytes(StandardCharsets.UTF_8);
            if(key.length<32) throw new IllegalArgumentException("JWT_SECRET needs at least 32 bytes");
        }
    }
    private static String encode(String value) { return ENCODER.encodeToString(value.getBytes(StandardCharsets.UTF_8)); }
    private byte[] sign(String input) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key,"HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.US_ASCII));
        } catch(java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    public String issue(String userId) {
        String body=HEADER+"."+encode(new Document("sub",userId).append("exp",Instant.now().plusSeconds(3600).getEpochSecond()).toJson());
        return body+"."+ENCODER.encodeToString(sign(body));
    }
    public String subject(String token) {
        if(token.length()>4096) throw new IllegalArgumentException("Invalid token");
        String[] parts=token.split("\\.",-1);
        if(parts.length!=3||!HEADER.equals(parts[0])||!MessageDigest.isEqual(sign(parts[0]+"."+parts[1]),DECODER.decode(parts[2])))
            throw new IllegalArgumentException("Invalid token");
        Document payload=Document.parse(new String(DECODER.decode(parts[1]),StandardCharsets.UTF_8));
        if(!(payload.get("exp") instanceof Number expiration)||expiration.longValue()<=Instant.now().getEpochSecond()||payload.getString("sub")==null)
            throw new IllegalArgumentException("Expired or invalid token");
        return payload.getString("sub");
    }
}
