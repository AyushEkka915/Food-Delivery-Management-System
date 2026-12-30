package com.fooddelivery.service.delivery;

import com.fooddelivery.config.JwtProperties;
import com.fooddelivery.exception.ApiException;
import com.fooddelivery.repository.OpenPoolCandidateCursor;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Objects;
import javax.crypto.SecretKey;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Signed, purpose-bound cursor. It contains traversal state only and expires after 30 minutes. */
@Component
public class OpenPoolDiscoveryCursorCodec {
    public static final int MAX_TOKEN_LENGTH = 2048;
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(30);
    private static final String TYPE = "open-pool-discovery-v1";
    private static final String TYPE_CLAIM = "typ";
    private static final String HIGH_WATER_CLAIM = "hwm";
    private static final String RELEASED_AT_CLAIM = "rat";
    private static final String POOL_ID_CLAIM = "pid";
    private static final String NEXT_PAGE_CLAIM = "pg";
    private static final String PAGE_SIZE_CLAIM = "psz";
    private static final String USER_ID_CLAIM = "uid";

    private final SecretKey signingKey;
    private final Clock clock;

    public OpenPoolDiscoveryCursorCodec(JwtProperties properties, Clock clock) {
        byte[] keyBytes = Decoders.BASE64.decode(properties.secret());
        if (keyBytes.length < 32) {
            throw new IllegalStateException("JWT secret is too short for continuation-token signing");
        }
        signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.clock = Objects.requireNonNull(clock);
    }

    public String encode(OpenPoolCandidateCursor cursor, int nextPage, int pageSize, long userId) {
        if (cursor == null || cursor.afterReleasedAt() == null || cursor.afterPoolId() == null || nextPage < 1
                || pageSize < 1 || userId <= 0) {
            throw new IllegalArgumentException("A progressed cursor and valid traversal binding are required");
        }
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(TOKEN_LIFETIME);
        String token = Jwts.builder().header().type("JWT").and()
                .claim(TYPE_CLAIM, TYPE)
                .claim(HIGH_WATER_CLAIM, cursor.upperBoundPoolId())
                .claim(RELEASED_AT_CLAIM, cursor.afterReleasedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                .claim(POOL_ID_CLAIM, cursor.afterPoolId())
                .claim(NEXT_PAGE_CLAIM, nextPage)
                .claim(PAGE_SIZE_CLAIM, pageSize)
                .claim(USER_ID_CLAIM, userId)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256).compact();
        if (token.length() > MAX_TOKEN_LENGTH) {
            throw new IllegalStateException("Generated discovery continuation token exceeds its size limit");
        }
        return token;
    }

    public DecodedCursor decode(String token) {
        if (token == null || token.length() > MAX_TOKEN_LENGTH || token.isBlank()) {
            throw invalid();
        }
        try {
            Jws<Claims> parsed = Jwts.parser().verifyWith(signingKey)
                    .clock(() -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token);
            if (!"HS256".equals(parsed.getHeader().getAlgorithm())
                    || !"JWT".equalsIgnoreCase(parsed.getHeader().getType())) {
                throw invalid();
            }
            Claims claims = parsed.getPayload();
            if (!TYPE.equals(claims.get(TYPE_CLAIM, String.class))) {
                throw invalid();
            }
            Long highWater = claims.get(HIGH_WATER_CLAIM, Long.class);
            String releasedAtText = claims.get(RELEASED_AT_CLAIM, String.class);
            Long poolId = claims.get(POOL_ID_CLAIM, Long.class);
            Integer page = claims.get(NEXT_PAGE_CLAIM, Integer.class);
            Integer pageSize = claims.get(PAGE_SIZE_CLAIM, Integer.class);
            Long userId = claims.get(USER_ID_CLAIM, Long.class);
            Date issuedAt = claims.getIssuedAt();
            Date expiresAt = claims.getExpiration();
            Instant now = clock.instant();
            if (highWater == null || highWater < 0 || poolId == null || poolId <= 0 || poolId > highWater
                    || releasedAtText == null || page == null || page < 1 || pageSize == null || pageSize < 1
                    || userId == null || userId <= 0 || issuedAt == null || expiresAt == null
                    || issuedAt.toInstant().isAfter(now)
                    || !expiresAt.toInstant().isAfter(issuedAt.toInstant())
                    || expiresAt.toInstant().isAfter(issuedAt.toInstant().plus(TOKEN_LIFETIME))) {
                throw invalid();
            }
            LocalDateTime releasedAt = LocalDateTime.parse(releasedAtText, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            return new DecodedCursor(new OpenPoolCandidateCursor(releasedAt, poolId, highWater), page,
                    pageSize, userId);
        } catch (RuntimeException exception) {
            if (exception instanceof ApiException apiException) {
                throw apiException;
            }
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DISCOVERY_CURSOR",
                "The discovery continuation token is invalid");
    }

    public record DecodedCursor(OpenPoolCandidateCursor cursor, int page, int pageSize, long userId) { }
}
