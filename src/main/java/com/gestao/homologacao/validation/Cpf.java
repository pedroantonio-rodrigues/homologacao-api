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
 * CPF sem máscara (11 números) com dígitos verificadores corretos.
 * {@code null} é aceito: a obrigatoriedade é responsabilidade de {@code @NotBlank}.
 */
@Documented
@Constraint(validatedBy = CpfValidator.class)
@Target({FIELD, PARAMETER})
@Retention(RUNTIME)
public @interface Cpf {

    String message() default "CPF inválido: informe 11 números, sem máscara, com dígitos verificadores corretos";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
