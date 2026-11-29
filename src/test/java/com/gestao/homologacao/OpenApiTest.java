package com.gestao.homologacao;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpenApiTest extends ApiIntegrationTest {

    private JsonNode documentacao() throws Exception {
        String json = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(json);
    }

    private List<String> parametros(JsonNode operacao) {
        List<String> nomes = new ArrayList<>();
        operacao.path("parameters").forEach(p -> nomes.add(p.path("name").asText()));
        return nomes;
    }

    private JsonNode schemaDoCorpo(JsonNode api, JsonNode operacao) {
        String referencia = operacao.at("/requestBody/content/application~1json/schema/$ref").asText();
        Assertions.assertTrue(referencia.startsWith("#/"), "Operação sem corpo JSON: " + operacao);
        return api.at(referencia.substring(1));
    }

    @Test
    void deveDocumentarACriacaoDeFuncionarioSomenteNaRotaDoParceiro() throws Exception {
        JsonNode api = documentacao();
        JsonNode caminhos = api.path("paths");

        JsonNode criacao = caminhos.path("/partners/{partnerId}/employees").path("post");
        Assertions.assertFalse(criacao.isMissingNode());
        Assertions.assertTrue(schemaDoCorpo(api, criacao).path("properties").has("position"));
        Assertions.assertFalse(caminhos.has("/employees/{partnerId}"));
        Assertions.assertFalse(caminhos.path("/employees/{id}").has("post"));
    }

    @Test
    void deveDocumentarARevisaoComCorpoESemParametrosNaUrl() throws Exception {
        JsonNode api = documentacao();
        JsonNode revisao = api.path("paths").path("/documents/{id}/status").path("patch");

        Assertions.assertEquals(List.of("id"), parametros(revisao));
        JsonNode schema = schemaDoCorpo(api, revisao);
        Assertions.assertEquals("[\"VALID\",\"REJECTED\"]", schema.at("/properties/status/enum").toString());
        Assertions.assertTrue(schema.path("properties").has("observation"));
    }

    @Test
    void deveDocumentarAPaginacaoEOCorpoDoParceiro() throws Exception {
        JsonNode api = documentacao();
        JsonNode caminhos = api.path("paths");

        Assertions.assertEquals(List.of("page", "size", "sort"),
                parametros(caminhos.path("/partners").path("get")));
        Assertions.assertEquals(List.of("status", "page", "size", "sort"),
                parametros(caminhos.path("/employees").path("get")));

        List<String> campos = new ArrayList<>();
        schemaDoCorpo(api, caminhos.path("/partners").path("post")).path("properties")
                .fieldNames().forEachRemaining(campos::add);
        Assertions.assertEquals(List.of("companyName", "cnpj"), campos);

        List<String> camposDocType = new ArrayList<>();
        schemaDoCorpo(api, caminhos.path("/document-types").path("post")).path("properties")
                .fieldNames().forEachRemaining(camposDocType::add);
        Assertions.assertEquals(List.of("name", "required"), camposDocType);
    }
}
