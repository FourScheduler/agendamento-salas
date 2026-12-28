package br.com.foursys.agendamento_salas.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static br.com.foursys.agendamento_salas.controller.MicrosoftSsoController.INICIO;
import static br.com.foursys.agendamento_salas.controller.MicrosoftSsoController.RETORNO;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sem ENTRA_ENABLED, o início e o retorno devolvem o navegador ao login como "indisponível". */
@ActiveProfiles("test")
@SpringBootTest(properties = "app.entra.enabled=false")
@AutoConfigureMockMvc

class MicrosoftSsoDesligadoTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void inicioEretornoRespondemIndisponivelSemExigirToken() throws Exception {
        for (String caminho : new String[]{INICIO, RETORNO}) {
            mvc.perform(get(caminho))
                    .andExpect(status().isSeeOther())
                    .andExpect(header().string(HttpHeaders.LOCATION, "/login?microsoft=indisponivel"));
        }
    }
}
