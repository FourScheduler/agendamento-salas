package br.com.foursys.agendamento_salas.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.function.Function;

@Service
public class JwtService {
    private final String secret;

    public JwtService(@Value("${app.jwt.secret}") String secret) {
        this.secret = secret;
    }

    @Value("${app.jwt.expiration-seconds}")
    private long expirationSeconds;

    public String generateToken(UserDetails userDetails) {
        Date expiration = Date.from(Instant.now().plusSeconds(expirationSeconds));

        return Jwts.builder()
                .subject(userDetails.getUsername())
                .issuedAt(new Date())
                .expiration(expiration)
                .signWith(getSigningKey())
                .compact();
    }

    /** Emite um token próprio do SSO; o login local continua sem claims de identidade Microsoft. */
    public String generateMicrosoftToken(MicrosoftPrincipal principal) {
        return Jwts.builder()
                .subject(principal.username())
                .claim("auth_provider", "microsoft")
                .claim("tid", principal.tenantId())
                .claim("oid", principal.objectId())
                .claim("email", principal.email())
                .claim("name", principal.nome())
                .claim("admin", principal.admin())
                .issuedAt(new Date())
                .expiration(Date.from(Instant.now().plusSeconds(expirationSeconds)))
                .signWith(getSigningKey())
                .compact();
    }

    /** Faz parsing assinado e verifica expiração antes de confiar nas claims. */
    public MicrosoftPrincipal extractMicrosoftPrincipal(String token) {
        Claims claims = extractClaim(token, Function.identity());
        if (!"microsoft".equals(claims.get("auth_provider", String.class))) {
            return null;
        }
        String tid = claims.get("tid", String.class);
        String oid = claims.get("oid", String.class);
        String email = claims.get("email", String.class);
        String name = claims.get("name", String.class);
        Object admin = claims.get("admin");
        if (claims.getExpiration() == null || !claims.getExpiration().after(new Date())
                || tid == null || oid == null || !java.util.UUID.fromString(tid).toString().equals(tid)
                || !java.util.UUID.fromString(oid).toString().equals(oid)
                || !claims.getSubject().equals(tid + ":" + oid)
                || !(admin instanceof Boolean) || email == null || email.isBlank()
                || name == null || name.isBlank()) {
            throw new IllegalArgumentException("Identidade Microsoft inválida");
        }
        return new MicrosoftPrincipal(tid, oid, email, name, (Boolean) admin);
    }

    private SecretKey getSigningKey() {

        return Keys.hmacShaKeyFor(
                Decoders.BASE64.decode(secret)
        );
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    private <T> T extractClaim(
            String token,
            Function<Claims, T> claimsResolver
    ) {
        Claims claims = Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();

        return claimsResolver.apply(claims);

    }
    public boolean isTokenValid(
            String token,
            UserDetails userDetails
    ) {
        String username = extractUsername(token);

        return username.equals(userDetails.getUsername())
                && !isTokenExpired(token);
    }

    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }
}
