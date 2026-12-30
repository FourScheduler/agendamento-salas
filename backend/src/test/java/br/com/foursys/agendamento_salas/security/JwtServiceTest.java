package br.com.foursys.agendamento_salas.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {
    private static final String SECRET = "Zm91cnNjaGVkdWxlci10b2tlbi1kZS10ZXN0ZS1uYW8tdXNhci1lbS1wcm9kdWNhbw==";
    private static final String TID = "11111111-1111-1111-1111-111111111111";
    private static final String OID = "22222222-2222-2222-2222-222222222222";

    @Test
    void tokenMicrosoftContemIdentidadeERejeitaIdentidadeNaoMicrosoft() {
        JwtService service = service();
        MicrosoftPrincipal principal = new MicrosoftPrincipal(TID, OID, "ana@foursys.com.br", "Ana", false);
        String token = service.generateMicrosoftToken(principal);
        assertEquals(principal, service.extractMicrosoftPrincipal(token));
        assertEquals(TID + ":" + OID, service.extractUsername(token));
    }

    @Test
    void duracaoDeUmaHoraParaUserEOitoHorasParaAdmin() {
        JwtService service = service();
        long comum = duracao(service.generateMicrosoftToken(new MicrosoftPrincipal(TID, OID, "a@foursys.com.br", "Ana", false)));
        long admin = duracao(service.generateMicrosoftToken(new MicrosoftPrincipal(TID, OID, "a@foursys.com.br", "Ana", true)));
        assertEquals(3600L, comum);
        assertEquals(28800L, admin);
    }

    private JwtService service() {
        JwtService service = new JwtService(SECRET);
        ReflectionTestUtils.setField(service, "expirationSeconds", 3600L);
        ReflectionTestUtils.setField(service, "adminExpirationSeconds", 28800L);
        return service;
    }

    private long duracao(String token) {
        var claims = Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .build().parseSignedClaims(token).getPayload();
        return (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
    }
}
