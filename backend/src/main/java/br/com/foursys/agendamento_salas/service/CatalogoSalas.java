package br.com.foursys.agendamento_salas.service;

import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties;
import br.com.foursys.agendamento_salas.config.CatalogoSalasProperties.SalaCatalogo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Catálogo das salas do escritório e das suas caixas no Exchange. Valida na subida: ids únicos, e-mails
 * válidos e sem repetição. Sala sem e-mail fica indisponível, sem impedir a aplicação de subir.
 * Uma configuração inválida interrompe a subida com {@link IllegalStateException}.
 */
@Service
@EnableConfigurationProperties(CatalogoSalasProperties.class)
public class CatalogoSalas {

    private static final Logger log = LoggerFactory.getLogger(CatalogoSalas.class);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final List<SalaCatalogo> salas;

    public CatalogoSalas(CatalogoSalasProperties propriedades) {
        this.salas = validar(propriedades.salas());
    }

    /** Todas as salas, na ordem do {@code salas.yaml}, inclusive as indisponíveis. */
    public List<SalaCatalogo> todas() {
        return salas;
    }

    /** Salas com caixa de e-mail, as únicas que podem ser consultadas e reservadas no Exchange. */
    public List<SalaCatalogo> disponiveis() {
        return salas.stream().filter(SalaCatalogo::disponivel).toList();
    }

    public Optional<SalaCatalogo> porId(Long id) {
        return salas.stream().filter(sala -> sala.id().equals(id)).findFirst();
    }

    public Optional<SalaCatalogo> porEmail(String email) {
        if (email == null) {
            return Optional.empty();
        }
        String procurado = email.trim().toLowerCase(Locale.ROOT);
        return salas.stream().filter(sala -> procurado.equals(sala.email())).findFirst();
    }

    private static List<SalaCatalogo> validar(List<SalaCatalogo> configuradas) {
        List<SalaCatalogo> validas = new ArrayList<>(configuradas.size());
        Set<Long> ids = new HashSet<>();
        Set<String> emails = new HashSet<>();

        for (SalaCatalogo sala : configuradas) {
            if (sala.id() == null) {
                throw new IllegalStateException("Catálogo de salas: sala sem id (" + sala.nome() + ").");
            }
            if (!ids.add(sala.id())) {
                throw new IllegalStateException("Catálogo de salas: id repetido " + sala.id() + ".");
            }
            if (sala.nome() == null || sala.nome().isBlank()) {
                throw new IllegalStateException("Catálogo de salas: sala " + sala.id() + " sem nome.");
            }
            if (sala.capacidade() != null && sala.capacidade() < 1) {
                throw new IllegalStateException("Catálogo de salas: capacidade inválida na sala " + sala.id() + ".");
            }
            validas.add(comEmailNormalizado(sala, emails));
        }

        log.info("Catálogo de salas carregado: {} salas, {} com caixa no Exchange.",
                validas.size(), validas.stream().filter(SalaCatalogo::disponivel).count());
        validas.stream().filter(sala -> !sala.disponivel())
                .forEach(sala -> log.warn("Sala {} ({}) sem e-mail no catálogo: indisponível para reserva.",
                        sala.id(), sala.nome()));
        return List.copyOf(validas);
    }

    private static SalaCatalogo comEmailNormalizado(SalaCatalogo sala, Set<String> emailsVistos) {
        if (sala.email() == null || sala.email().isBlank()) {
            return new SalaCatalogo(sala.id(), sala.nome(), null, sala.capacidade(), sala.localizacao(), sala.restrita());
        }
        String email = sala.email().trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw new IllegalStateException(
                    "Catálogo de salas: e-mail inválido na sala " + sala.id() + ": " + sala.email() + ".");
        }
        if (!emailsVistos.add(email)) {
            throw new IllegalStateException("Catálogo de salas: e-mail repetido " + email + ".");
        }
        return new SalaCatalogo(sala.id(), sala.nome(), email, sala.capacidade(), sala.localizacao(), sala.restrita());
    }
}
