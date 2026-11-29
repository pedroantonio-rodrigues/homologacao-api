package com.gestao.homologacao.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * CNPJ sem máscara, numérico ou alfanumérico: 12 posições com números ou letras maiúsculas
 * seguidas de 2 dígitos verificadores numéricos corretos.
 * {@code null} é aceito: a obrigatoriedade é responsabilidade de {@code @NotBlank}.
 */
@Documented
@Constraint(validatedBy = CnpjValidator.class)
@Target({FIELD, PARAMETER})
@Retention(RUNTIME)
public @interface Cnpj {

    String message() default "CNPJ inválido: informe 14 caracteres, sem máscara, com letras maiúsculas "
            + "e dígitos verificadores corretos";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
