package com.gestao.homologacao.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * Regras da revisão de documento: o status deve ser {@code VALID} ou {@code REJECTED} e a rejeição
 * exige uma observação não vazia. Status {@code null} é tratado por {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = DocumentReviewValidator.class)
@Target(TYPE)
@Retention(RUNTIME)
public @interface ValidDocumentReview {

    String message() default "Revisão de documento inválida";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
