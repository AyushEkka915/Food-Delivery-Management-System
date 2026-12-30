package com.fooddelivery.service.delivery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fooddelivery.config.JwtProperties;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.OpenPoolCandidateCursor;
import com.fooddelivery.security.InvalidAccessTokenException;
import com.fooddelivery.security.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenPoolDiscoveryCursorCodecTest {
    private static final Instant NOW = Instant.parse("2026-11-03T10:00:00Z");
    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final JwtProperties properties = properties(KEY);
    private final OpenPoolDiscoveryCursorCodec codec = new OpenPoolDiscoveryCursorCodec(properties, clock);

    @Test
    void preservesMicrosecondCursorPrecisionAndCompositeKeysetTieBreaker() {
        LocalDateTime releasedAt = LocalDateTime.parse("2026-11-03T15:30:00.123456");
        String token = codec.encode(new OpenPoolCandidateCursor(releasedAt, 32L, 100L), 2, 20, 71L);

        OpenPoolDiscoveryCursorCodec.DecodedCursor decoded = codec.decode(token);
        assertEquals(releasedAt, decoded.cursor().afterReleasedAt());
        assertEquals(32L, decoded.cursor().afterPoolId());
        assertEquals(100L, decoded.cursor().upperBoundPoolId());
        assertEquals(2, decoded.page());
        assertEquals(20, decoded.pageSize());
        assertEquals(71L, decoded.userId());

        LocalDateTime sameTimestamp = LocalDateTime.parse("2026-11-03T15:30:00.123456");
        assertEquals(releasedAt, sameTimestamp);
        org.junit.jupiter.api.Assertions.assertTrue(33L > decoded.cursor().afterPoolId(),
                "A same-timestamp row with a greater ID continues after this keyset position");
    }

    @Test
    void rejectsMalformedTruncatedTamperedAndOversizedTokens() {
        assertInvalid("not-a-jwt");
        String valid = validToken();
        assertInvalid(valid.substring(0, valid.length() - 4));
        assertInvalid(valid.substring(0, valid.length() - 1) + (valid.endsWith("A") ? "B" : "A"));
        assertInvalid("x".repeat(OpenPoolDiscoveryCursorCodec.MAX_TOKEN_LENGTH + 1));
    }

    @Test
    void rejectsWrongPurposeUnsupportedAlgorithmAndWrongHeaderType() {
        String ordinaryJwt = Jwts.builder().subject("71").issuedAt(Date.from(NOW))
                .expiration(Date.from(NOW.plusSeconds(60))).signWith(Keys.hmacShaKeyFor(KEY), Jwts.SIG.HS256).compact();
        assertInvalid(ordinaryJwt);

        byte[] longKey = new byte[64];
        OpenPoolDiscoveryCursorCodec longKeyCodec = new OpenPoolDiscoveryCursorCodec(properties(longKey), clock);
        String unsupportedAlgorithm = Jwts.builder().claim("typ", "open-pool-discovery-v1")
                .signWith(Keys.hmacShaKeyFor(longKey), Jwts.SIG.HS384).compact();
        assertInvalid(() -> longKeyCodec.decode(unsupportedAlgorithm));

        String wrongType = Jwts.builder().header().type("NOT-JWT").and()
                .claim("typ", "open-pool-discovery-v1").signWith(Keys.hmacShaKeyFor(KEY), Jwts.SIG.HS256).compact();
        assertInvalid(wrongType);
    }

    @Test
    void bindsCursorToPageSizeAndAuthenticatedUser() {
        String token = validToken();
        OpenPoolDiscoveryCursorCodec.DecodedCursor decoded = codec.decode(token);
        assertEquals(20, decoded.pageSize());
        assertEquals(71L, decoded.userId());
        org.junit.jupiter.api.Assertions.assertNotEquals(10, decoded.pageSize());
        org.junit.jupiter.api.Assertions.assertNotEquals(72L, decoded.userId());
    }

    @Test
    void ordinaryAccessTokenCannotBeUsedAsDiscoveryCursor() {
        String accessToken = Jwts.builder().subject("71").claim("email", "partner@example.test")
                .claim("authorities", List.of("ROLE_DELIVERY_PARTNER"))
                .id("access-token-id").issuedAt(Date.from(NOW)).expiration(Date.from(NOW.plusSeconds(900)))
                .signWith(Keys.hmacShaKeyFor(KEY), Jwts.SIG.HS256).compact();
        assertInvalid(accessToken);
    }

    @Test
    void rejectsExpiredCursorUsingInjectedClock() {
        Clock later = Clock.fixed(NOW.plusSeconds(1801), ZoneOffset.UTC);
        OpenPoolDiscoveryCursorCodec expiredCodec = new OpenPoolDiscoveryCursorCodec(properties, later);
        assertInvalid(() -> expiredCodec.decode(validToken()));
    }

    @Test
    void rejectsCursorIssuedInTheFuture() {
        String futureIssued = Jwts.builder().header().type("JWT").and()
                .claim("typ", "open-pool-discovery-v1")
                .claim("hwm", 100L).claim("rat", "2026-11-03T15:30:00.123456")
                .claim("pid", 32L).claim("pg", 2).claim("psz", 20).claim("uid", 71L)
                .issuedAt(Date.from(NOW.plusSeconds(1))).expiration(Date.from(NOW.plusSeconds(1800)))
                .signWith(Keys.hmacShaKeyFor(KEY), Jwts.SIG.HS256).compact();
        assertInvalid(futureIssued);
    }

    @Test
    void discoveryCursorCannotBeUsedAsAnAccessToken() {
        JwtService jwtService = new JwtService(properties, clock);
        String token = validToken();
        assertThrows(InvalidAccessTokenException.class, () -> jwtService.validateAccessToken(token));
    }

    private String validToken() {
        return codec.encode(new OpenPoolCandidateCursor(
                LocalDateTime.parse("2026-11-03T15:30:00.123456"), 32L, 100L), 2, 20, 71L);
    }

    private void assertInvalid(String token) {
        assertInvalid(() -> codec.decode(token));
    }

    private static void assertInvalid(org.junit.jupiter.api.function.Executable executable) {
        ApiException exception = assertThrows(ApiException.class, executable);
        assertEquals("INVALID_DISCOVERY_CURSOR", exception.getCode());
    }

    private static JwtProperties properties(byte[] key) {
        return new JwtProperties(Base64.getEncoder().encodeToString(key), 15, 7);
    }
}
