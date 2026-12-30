package br.com.foursys.agendamento_salas.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Catálogo de salas lido de {@code salas.yaml} (importado em {@code application.yaml}), sob {@code app.catalogo}.
 * Fonte dos ids, nomes, capacidades e e-mails das caixas de sala no Exchange; a validação fica em
 * {@code CatalogoSalas}.
 *
 * @param salas salas do escritório; lista ausente equivale a catálogo vazio
 */
@ConfigurationProperties(prefix = "app.catalogo")
public record CatalogoSalasProperties(List<SalaCatalogo> salas) {

    public CatalogoSalasProperties {
        salas = salas == null ? List.of() : List.copyOf(salas);
    }

    /**
     * Uma sala do catálogo.
     *
     * @param id          mesmo id usado pelo frontend ({@code mapa-mock.ts}, {@code SALAS_BASE})
     * @param email       caixa da sala no Exchange; em branco deixa a sala indisponível para reserva
     * @param capacidade  nulo quando a sala não limita pessoas

     * @param restrita    {@code true} para reserva exclusiva do perfil ADMIN
     */
    public record SalaCatalogo(
            Long id,
            String nome,
            String email,
            Integer capacidade,
            String localizacao,
            boolean restrita
    ) {

        /** Só salas com caixa de e-mail podem ser consultadas e reservadas no Exchange. */
        public boolean disponivel() {
            return email != null && !email.isBlank();
        }
    }
}
