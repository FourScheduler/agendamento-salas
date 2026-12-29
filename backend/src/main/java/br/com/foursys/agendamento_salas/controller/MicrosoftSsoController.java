package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.service.MicrosoftAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Login com a conta Microsoft (Entra ID). O Spring Security conduz o fluxo
 * OAuth2/OIDC; aqui o retorno guarda por 60 segundos a identidade validada
 * (tid + oid) na sessão e devolve o navegador ao portal. O frontend troca essa
 * identidade pelo token JWT da aplicação em {@link #SESSAO}, uma única vez.
 */
@RestController
public class MicrosoftSsoController {

    /** Identificador do registro OAuth2; compõe o caminho de início do fluxo. */
    public static final String REGISTRO = "entra";
    public static final String BASE_AUTORIZACAO = "/oauth2/authorization";
    public static final String INICIO = BASE_AUTORIZACAO + "/" + REGISTRO;
    /** Redirect URI cadastrada no Entra (Authentication > Web), via porta 4200 no ambiente local. */
    public static final String RETORNO = "/api/auth/sso/retorno/microsoft";
    public static final String SESSAO = "/api/auth/sso/sessao";

    private static final String IDENTIDADE_PENDENTE = MicrosoftSsoController.class.getName() + ".identidade";
    private static final int VALIDADE_SEGUNDOS = 60;
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private final MicrosoftAuthService authService;

    public MicrosoftSsoController(MicrosoftAuthService authService) {
        this.authService = authService;
    }

    /** Só responde quando o SSO está desligado; ligado, o filtro do Spring Security atende antes. */
    @GetMapping({INICIO, RETORNO})
    public void indisponivel(HttpServletResponse response) {
        retornarAoLogin(response, "indisponivel");
    }

    @PostMapping(path = SESSAO, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> trocarSessao(HttpServletRequest request) {
        HttpSession sessao = request.getSession(false);
        if (sessao == null || !(sessao.getAttribute(IDENTIDADE_PENDENTE) instanceof IdentidadePendente pendente)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }

        Identidade identidade = pendente.identidade().getAndSet(null);
        if (identidade == null || !Instant.now().isBefore(identidade.expiraEm())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }

        String token = authService.gerarToken(identidade.tenantId(), identidade.objectId(),
                identidade.email(), identidade.nome(), identidade.admin());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.TEXT_PLAIN).body(token);

    }

    public void concluir(HttpServletRequest request, HttpServletResponse response, Authentication auth, String tenant) {
        encerrarTemporaria(request);
        if (auth.getPrincipal() instanceof OidcUser usuario) {
            String tid = usuario.getIdToken().getClaimAsString("tid");
            String oid = usuario.getIdToken().getClaimAsString("oid");
            String email = usuario.getIdToken().getClaimAsString("email");
            if (email == null || email.isBlank()) {
                email = usuario.getIdToken().getClaimAsString("preferred_username");
            }
            String nome = usuario.getIdToken().getClaimAsString("name");
            if (tenant.equals(tid) && oid != null && UUID.matcher(oid).matches()
                    && email != null && !email.isBlank()) {
                // Somente a App Role no ID token validado concede ADMIN; perfil local não participa.
                List<String> roles = usuario.getIdToken().getClaimAsStringList("roles");
                boolean admin = roles != null && roles.contains("ADMIN");
                HttpSession sessao = request.getSession(true);
                sessao.setMaxInactiveInterval(VALIDADE_SEGUNDOS);
                Identidade identidade = new Identidade(tid, oid, email, nome == null || nome.isBlank() ? email : nome,
                        admin, Instant.now().plusSeconds(VALIDADE_SEGUNDOS));

                sessao.setAttribute(IDENTIDADE_PENDENTE, new IdentidadePendente(new AtomicReference<>(identidade)));
                retornarAoLogin(response, "sucesso");
                return;
            }
        }
        retornarAoLogin(response, "falha");
    }

    public void falha(HttpServletRequest request, HttpServletResponse response, AuthenticationException erro) {
        encerrarTemporaria(request);
        boolean cancelado = erro instanceof OAuth2AuthenticationException oauth
                && "access_denied".equals(oauth.getError().getErrorCode());
        retornarAoLogin(response, cancelado ? "cancelado" : "falha");
    }

    private static void encerrarTemporaria(HttpServletRequest request) {
        HttpSession sessao = request.getSession(false);
        if (sessao != null) {
            sessao.invalidate();
        }
    }

    private static void retornarAoLogin(HttpServletResponse response, String status) {
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader(HttpHeaders.LOCATION, "/login?microsoft=" + status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private record Identidade(String tenantId, String objectId, String email, String nome,
                             boolean admin, Instant expiraEm) {

    }

    private record IdentidadePendente(AtomicReference<Identidade> identidade) {
    }
}
