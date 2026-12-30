package br.com.foursys.agendamento_salas.controller;

import br.com.foursys.agendamento_salas.domain.Usuario;
import br.com.foursys.agendamento_salas.enums.PerfilUsuario;
import br.com.foursys.agendamento_salas.port.out.UsuarioRepositoryPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import br.com.foursys.agendamento_salas.port.out.CalendarProvider;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;

import java.util.List;
import java.util.Map;

import static br.com.foursys.agendamento_salas.controller.MicrosoftSsoController.INICIO;
import static br.com.foursys.agendamento_salas.controller.MicrosoftSsoController.RETORNO;
import static br.com.foursys.agendamento_salas.controller.MicrosoftSsoController.SESSAO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "app.entra.enabled=true",
        "app.entra.tenant-id=8f3cafe0-bbf4-49a1-b476-76d5e343c5bc",
        "app.entra.client-id=4edb4f76-737e-46c4-a9b6-1b69eb4fec5f",
        "app.entra.client-secret=segredo-de-teste"
})
@AutoConfigureMockMvc
@Transactional
class MicrosoftSsoTests {

    private static final String TENANT = "8f3cafe0-bbf4-49a1-b476-76d5e343c5bc";
    private static final String OBJECT_ID = "3d54525b-ea1c-4afa-93fe-ac7771ca3c5d";
    private static final String EMAIL = "lucas.microsoft@exemplo.com";

    /** A busca de salas consulta o calendário; aqui ele é simulado (devolve lista vazia). */
    @MockitoBean
    private CalendarProvider calendario;
    @Autowired
    private MockMvc mvc;

    @Autowired
    private MicrosoftSsoController controlador;
    @Autowired
    private UsuarioRepositoryPort usuarios;

    @Test
    void iniciaNoTenantComRedirectUriDaPorta4200ComPkceEExigeOEstadoDaMesmaSessao() throws Exception {
        var inicio = mvc.perform(get(INICIO)).andExpect(status().isFound()).andReturn();
        var location = URI.create(inicio.getResponse().getHeader(HttpHeaders.LOCATION));
        assertThat(location.getHost()).isEqualTo("login.microsoftonline.com");
        assertThat(location.getPath()).isEqualTo("/" + TENANT + "/oauth2/v2.0/authorize");
        var parametros = UriComponentsBuilder.fromUriString("?" + location.getQuery()).build().getQueryParams();
        assertThat(URLDecoder.decode(parametros.getFirst("redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo("http://localhost:4200/api/auth/sso/retorno/microsoft");

        assertThat(parametros.getFirst("response_type")).isEqualTo("code");
        assertThat(parametros.getFirst("code_challenge_method")).isEqualTo("S256");
        assertThat(parametros.getFirst("nonce")).isNotBlank();
        // Agenda do próprio usuário (delegada) e refresh token para renovar o acesso sem novo login.
        assertThat(URLDecoder.decode(parametros.getFirst("scope"), StandardCharsets.UTF_8))
                .isEqualTo("openid profile Calendars.ReadWrite offline_access");

        String estado = parametros.getFirst("state");
        assertThat(estado).isNotBlank();

        // Sem a sessão que iniciou o fluxo, o retorno é recusado.
        mvc.perform(get(RETORNO).param("error", "access_denied").param("state", estado))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/login?microsoft=falha"));
        // Com a mesma sessão, o cancelamento na Microsoft vira "cancelado".
        mvc.perform(get(RETORNO).param("error", "access_denied").param("state", estado)
                        .session((MockHttpSession) inicio.getRequest().getSession(false)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/login?microsoft=cancelado"));
    }

    @Test
    void identidadeSemCadastroEmiteTokenUmaUnicaVezSemPrivilegio() throws Exception {
        MockHttpSession sessao = simularIdentidadeValidada(TENANT, List.of());

        assertThat(sessao.getMaxInactiveInterval()).isEqualTo(60);

        var troca = mvc.perform(post(SESSAO).session(sessao).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn();

        String token = troca.getResponse().getContentAsString();
        assertThat(token).isNotBlank();
        mvc.perform(get("/api/usuarios/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.perfilUsuario").value("USER"))
                .andExpect(jsonPath("$.id").doesNotExist());
        mvc.perform(get("/api/usuarios").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/salas/admin/criar").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/agendamento/busca?todosUsuarios=true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("O usuário não tem permissão para realizar essa ação."));
        // Reservas já funcionam com o calendário Microsoft: a própria agenda responde 200 (aqui, vazia).
        mvc.perform(get("/api/agendamento/busca").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        // O assistente segue bloqueado para o login Microsoft até a Parte 4.
        mvc.perform(get("/api/ollama/1/interpretar?mensagem=teste")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("O assistente aguarda integração com Microsoft Graph."));


        mvc.perform(post(SESSAO).session(sessao).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void emailCoincidenteNaoConcedePerfilDoCadastroLocal() throws Exception {
        criarUsuario(false);
        String token = mvc.perform(post(SESSAO).session(simularIdentidadeValidada(TENANT, List.of()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/usuarios/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(jsonPath("$.perfilUsuario").value("USER"))
                .andExpect(jsonPath("$.id").doesNotExist());
        verificarDisponibilidade(token, 400);
    }

    @Test
    void appRoleAdminAutorizaAdministracaoEReservasNoCalendarioMasNaoListaDeTodos() throws Exception {


        String token = mvc.perform(post(SESSAO).session(simularIdentidadeValidada(TENANT, List.of("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(get("/api/usuarios/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(jsonPath("$.perfilUsuario").value("ADMIN"));
        mvc.perform(get("/api/usuarios").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        // Só se enxerga a própria agenda: a lista de todos os usuários não existe sem banco.
        mvc.perform(get("/api/agendamento/busca?todosUsuarios=true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        verificarDisponibilidade(token, 200);

    }

    private void verificarDisponibilidade(String token, int esperado) throws Exception {
        mvc.perform(get("/api/salas/disponiveis")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("data", LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY)).toString())
                        .param("horaInicio", "09:00")
                        .param("horaFim", "11:15")
                        .param("qntdPessoas", "1"))
                .andExpect(status().is(esperado));
    }

    @Test

    void tenantDiferenteNaoCriaIdentidade() {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        controlador.concluir(request, response, autenticacao("00000000-0000-0000-0000-000000000000"), TENANT);

        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?microsoft=falha");
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void trocaSemSessaoPendenteERecusada() throws Exception {
        mvc.perform(post(SESSAO).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    private void criarUsuario(boolean vinculado) {
        Usuario usuario = new Usuario();
        usuario.setNome("Lucas");
        usuario.setEmail(EMAIL);
        usuario.setPassword("hash-de-teste");
        usuario.setPerfilUsuario(PerfilUsuario.ADMIN);
        if (vinculado) {
            usuario.setMicrosoftTenantId(TENANT);
            usuario.setMicrosoftObjectId(OBJECT_ID);
        }
        usuarios.salvar(usuario);
    }

    private MockHttpSession simularIdentidadeValidada(String tenant, List<String> roles) {

        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        controlador.concluir(request, response, autenticacao(tenant, roles), TENANT);
        assertThat(response.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?microsoft=sucesso");

        return (MockHttpSession) request.getSession(false);
    }

    private static UsernamePasswordAuthenticationToken autenticacao(String tenant) {
        return autenticacao(tenant, List.of());
    }

    private static UsernamePasswordAuthenticationToken autenticacao(String tenant, List<String> roles) {
        Instant agora = Instant.now();
        var token = new OidcIdToken("id-token-de-teste", agora, agora.plusSeconds(600),
                Map.of("sub", "subject", "tid", tenant, "oid", OBJECT_ID, "email", EMAIL,
                        "name", "Lucas", "roles", roles));

        return UsernamePasswordAuthenticationToken.authenticated(new DefaultOidcUser(List.of(), token), null, List.of());
    }
}
