package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties;
import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CatalogoSalasTests {

    private static final Path MAPA_MOCK = Path.of("..", "frontend", "src", "app", "core", "data", "mapa-mock.ts");
    private static final Pattern LINHA_SALA =
            Pattern.compile("\\{ id: (\\d+), nome: '([^']+)', capacidade: (\\d+|null)");

    @Test
    void catalogoRealTem16SalasEIdsIguaisAosDoMapaDoFrontend() throws IOException {

        assumeTrue(Files.exists(MAPA_MOCK), "mapa-mock.ts não encontrado a partir de backend/");
        CatalogoSalas catalogo = catalogoReal();

        Map<Long, String> esperado = new HashMap<>();
        Matcher linha = LINHA_SALA.matcher(Files.readString(MAPA_MOCK));
        while (linha.find()) {
            esperado.put(Long.valueOf(linha.group(1)), linha.group(2) + "|" + linha.group(3));
        }

        Map<Long, String> atual = new HashMap<>();
        catalogo.todas().forEach(sala -> atual.put(sala.id(), sala.nome() + "|" + sala.capacidade()));

        assertThat(esperado).hasSize(16);

        assertThat(atual).isEqualTo(esperado);
    }

    @Test
    void catalogoRealTem16EmailsUnicosDeCaixasDaTI() throws IOException {
        List<String> emails = catalogoReal().disponiveis().stream().map(SalaCatalogo::email).toList();

        assertThat(emails).hasSize(16);
        assertThat(new HashSet<>(emails)).hasSize(16);
        assertThat(emails).allMatch(email -> email.endsWith("@foursys.com.br"));
        assertThat(emails).contains("sala_03@foursys.com.br", "sala_focus@foursys.com.br",
                "salacomp_04@foursys.com.br", "cabinetambore_07@foursys.com.br",
                "reuniao_sociosdiretoria@foursys.com.br");
    }

    @Test
    void arenaNaoEReservavelPorNinguemEPortantoNaoEstaNoCatalogo() throws IOException {
        CatalogoSalas catalogo = catalogoReal();

        assertThat(catalogo.porId(9L)).isEmpty();
        assertThat(catalogo.todas()).extracting(SalaCatalogo::nome).doesNotContain("Arena");
        assertThat(catalogo.disponiveis()).extracting(SalaCatalogo::id).doesNotContain(9L);
    }


    @Test
    void reuniaoDiretoriaTemCaixaEContinuaRestritaAAdmin() throws IOException {
        SalaCatalogo diretoria = catalogoReal().porId(10L).orElseThrow();

        assertThat(diretoria.email()).isEqualTo("reuniao_sociosdiretoria@foursys.com.br");
        assertThat(diretoria.disponivel()).isTrue();
        assertThat(diretoria.restrita()).isTrue();
        assertThat(diretoria.capacidade()).isEqualTo(4);
    }


    @Test
    void capacidadesDasCabinesSeguemOMapa() throws IOException {
        CatalogoSalas catalogo = catalogoReal();

        assertThat(List.of(11L, 12L, 13L, 14L, 15L, 16L, 17L))
                .extracting(id -> catalogo.porId(id).orElseThrow().capacidade())
                .containsExactly(1, 1, 4, 1, 4, 1, 1);
    }

    @Test
    void buscaPorEmailIgnoraMaiusculasEEspacos() throws IOException {
        CatalogoSalas catalogo = catalogoReal();

        assertThat(catalogo.porEmail("  SALA_03@Foursys.com.br ")).map(SalaCatalogo::id).contains(3L);
        assertThat(catalogo.porEmail("naoexiste@foursys.com.br")).isEmpty();
        assertThat(catalogo.porEmail(null)).isEmpty();
    }

    @Test
    void falhaNaSubidaComIdDuplicado() {
        assertThatThrownBy(() -> catalogo(
                sala(1L, "Sala 01", "sala_01@foursys.com.br"),
                sala(1L, "Sala 02", "sala_02@foursys.com.br")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("id repetido 1");
    }

    @Test
    void falhaNaSubidaComEmailRepetidoMesmoComCaixaDiferente() {
        assertThatThrownBy(() -> catalogo(
                sala(1L, "Sala 01", "sala_01@foursys.com.br"),
                sala(2L, "Sala 02", "SALA_01@foursys.com.br")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("e-mail repetido");
    }

    @Test
    void falhaNaSubidaComEmailInvalido() {
        assertThatThrownBy(() -> catalogo(sala(1L, "Sala 01", "isto-nao-e-email")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("e-mail inválido");
    }

    @Test
    void falhaNaSubidaComSalaSemIdOuSemNome() {
        assertThatThrownBy(() -> catalogo(sala(null, "Sala 01", "sala_01@foursys.com.br")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> catalogo(sala(1L, " ", "sala_01@foursys.com.br")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void salaSemEmailOuComEmailEmBrancoSobeComoIndisponivel() {
        CatalogoSalas catalogo = catalogo(
                sala(1L, "Sala 01", null),
                sala(2L, "Sala 02", "  "),
                sala(3L, "Sala 03", "sala_03@foursys.com.br"));

        assertThat(catalogo.todas()).hasSize(3);
        assertThat(catalogo.disponiveis()).extracting(SalaCatalogo::id).containsExactly(3L);
    }

    @Test
    void catalogoVazioSobeSemSalas() {
        assertThat(new CatalogoSalas(new CatalogoSalasProperties(null)).todas()).isEmpty();
    }

    private static CatalogoSalas catalogo(SalaCatalogo... salas) {
        return new CatalogoSalas(new CatalogoSalasProperties(List.of(salas)));
    }

    private static SalaCatalogo sala(Long id, String nome, String email) {
        return new SalaCatalogo(id, nome, email, 5, "Tamboré", false);
    }

    /** Carrega o salas.yaml de verdade, como o Spring faz via spring.config.import. */
    private static CatalogoSalas catalogoReal() throws IOException {
        List<PropertySource<?>> fontes = new YamlPropertySourceLoader().load("salas", new ClassPathResource("salas.yaml"));
        CatalogoSalasProperties propriedades = new Binder(ConfigurationPropertySources.from(fontes.get(0)))
                .bind("app.catalogo", CatalogoSalasProperties.class)
                .get();
        return new CatalogoSalas(propriedades);
    }
}
