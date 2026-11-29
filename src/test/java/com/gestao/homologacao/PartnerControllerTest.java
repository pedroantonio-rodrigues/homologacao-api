package com.gestao.homologacao;

import com.gestao.homologacao.entities.Partner;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;

import java.util.HashMap;
import java.util.Map;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PartnerControllerTest extends ApiIntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"11222333000181", "12ABC34501DE35"})
    void deveCriarParceiroPendenteMantendoAsChavesDaResposta(String cnpj) throws Exception {
        enviar(POST, "/partners", Map.of("companyName", "Energia Total", "cnpj", cnpj))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys()", containsInAnyOrder(
                        "id", "companyName", "cnpj", "partnerStatus", "createdAt")))
                .andExpect(jsonPath("$.cnpj").value(cnpj))
                .andExpect(jsonPath("$.partnerStatus").value("PENDING"));
    }

    @Test
    void naoDeveUsarIdNemStatusEnviadosPeloCliente() throws Exception {
        Partner existente = criarParceiro("11222333000181");

        enviar(POST, "/partners", Map.of("id", existente.getId(), "companyName", "Outra empresa",
                "cnpj", "12345678000195", "partnerStatus", "APPROVED", "createdAt", "2000-01-01T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(not(existente.getId().intValue())))
                .andExpect(jsonPath("$.partnerStatus").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value(not("2000-01-01T00:00:00")));

        Assertions.assertEquals(2, contar("partners"));
        Assertions.assertEquals(existente.getCompanyName(),
                partnerRepository.findById(existente.getId()).orElseThrow().getCompanyName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"11222333000182", "11.222.333/0001-81", "00000000000000", "12abc34501de35"})
    void naoDeveCriarParceiroComCnpjInvalido(String cnpj) throws Exception {
        esperarErroNoCampo(enviar(POST, "/partners", Map.of("companyName", "Empresa", "cnpj", cnpj)), "cnpj");
        Assertions.assertEquals(0, contar("partners"));
    }

    @Test
    void naoDeveCriarParceiroSemCnpj() throws Exception {
        esperarErroNoCampo(enviar(POST, "/partners", Map.of("companyName", "Empresa")), "cnpj");
        Assertions.assertEquals(0, contar("partners"));
    }

    @Test
    void naoDeveCriarParceiroSemRazaoSocialOuComRazaoSocialLongaDemais() throws Exception {
        Map<String, String> corpo = new HashMap<>(Map.of("cnpj", "11222333000181"));
        esperarErroNoCampo(enviar(POST, "/partners", corpo), "companyName");

        corpo.put("companyName", "   ");
        esperarErroNoCampo(enviar(POST, "/partners", corpo), "companyName");

        corpo.put("companyName", "a".repeat(256));
        esperarErroNoCampo(enviar(POST, "/partners", corpo), "companyName");

        corpo.put("companyName", "a".repeat(255));
        enviar(POST, "/partners", corpo).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"11222333000181", "11.222.333/0001-81"})
    void naoDeveRepetirCnpjMesmoQueOCadastroAntigoTenhaMascara(String cnpjGravado) throws Exception {
        criarParceiro(cnpjGravado);

        esperarErro(enviar(POST, "/partners", Map.of("companyName", "Empresa", "cnpj", "11222333000181")), 409)
                .andExpect(jsonPath("$.message").value("Já existe um parceiro cadastrado com este CNPJ"));
        Assertions.assertEquals(1, contar("partners"));
    }

    @Test
    void oBancoDeveBarrarCnpjRepetidoQueEscapeDaVerificacaoDoServico() {
        criarParceiro("12ABC34501DE35");

        Assertions.assertThrows(DataIntegrityViolationException.class,
                () -> criarParceiro("12.abc.345/01de-35"));
        Assertions.assertEquals(1, contar("partners"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "", "[]", "{\"companyName\": {}}"})
    void deveResponder400ParaCorpoIlegivel(String corpo) throws Exception {
        esperarErro(enviar(POST, "/partners", corpo), 400);
    }

    @Test
    void deveResponderEmApiErrorParaRotaInexistenteMetodoETipoDeConteudoNaoAceitos() throws Exception {
        esperarErro(enviar(POST, "/rota-inexistente", "{}"), 404);
        esperarErro(enviar(PUT, "/partners", "{}"), 405);
        esperarErro(mockMvc.perform(post("/partners").contentType(MediaType.TEXT_PLAIN).content("x")), 415);
    }
}
