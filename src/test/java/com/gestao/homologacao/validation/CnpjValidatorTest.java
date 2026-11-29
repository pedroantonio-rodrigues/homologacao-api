package com.gestao.homologacao.validation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CnpjValidatorTest {

    private final CnpjValidator validator = new CnpjValidator();

    @ParameterizedTest
    @ValueSource(strings = {
            "11222333000181", "12345678000195",
            "12ABC34501DE35"}) // exemplo oficial da Receita Federal e do Serpro: 12.ABC.345/01DE-35
    void deveAceitarCnpjNumericoEAlfanumericoComDigitosCorretos(String cnpj) {
        Assertions.assertTrue(validator.isValid(cnpj, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "11222333000182", "11222333000171", "12ABC34501DE36", "12ABD34501DE35", // dígitos errados
            "00000000000000", "11111111111111", "AAAAAAAAAAAAAA",                   // sequências repetidas
            "11.222.333/0001-81", "12.ABC.345/01DE-35",                             // máscara
            "12abc34501de35",                                                       // minúsculas
            "12ABC34501DEA5", "12ABC34501DE3A",                                     // dígito não numérico
            "1122233300018", "112223330001810", "12ÁBC34501DE35", "", "              "})
    void naoDeveAceitarCnpjInvalido(String cnpj) {
        Assertions.assertFalse(validator.isValid(cnpj, null));
    }

    @Test
    void deveAceitarNuloPoisAObrigatoriedadeEDeOutraAnotacao() {
        Assertions.assertTrue(validator.isValid(null, null));
    }
}
