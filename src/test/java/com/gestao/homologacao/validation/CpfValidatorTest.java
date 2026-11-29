package com.gestao.homologacao.validation;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CpfValidatorTest {

    private final CpfValidator validator = new CpfValidator();

    @ParameterizedTest
    @ValueSource(strings = {"52998224725", "11144477735", "12345678909", "00000000191"})
    void deveAceitarCpfComDigitosCorretos(String cpf) {
        Assertions.assertTrue(validator.isValid(cpf, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "52998224724", "52998224715", "12345678900",         // dígitos verificadores errados
            "00000000000", "11111111111", "99999999999",         // sequências repetidas
            "529.982.247-25", "5299822472", "529982247250",      // máscara e tamanho
            "5299822472A", " 52998224725", "", "           "})
    void naoDeveAceitarCpfInvalido(String cpf) {
        Assertions.assertFalse(validator.isValid(cpf, null));
    }

    @Test
    void deveAceitarNuloPoisAObrigatoriedadeEDeOutraAnotacao() {
        Assertions.assertTrue(validator.isValid(null, null));
    }
}
