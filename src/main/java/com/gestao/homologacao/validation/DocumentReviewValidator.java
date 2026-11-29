package com.gestao.homologacao.validation;

import com.gestao.homologacao.dto.DocumentReviewRequestDTO;
import com.gestao.homologacao.enums.DocumentStatus;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class DocumentReviewValidator implements ConstraintValidator<ValidDocumentReview, DocumentReviewRequestDTO> {

    @Override
    public boolean isValid(DocumentReviewRequestDTO review, ConstraintValidatorContext context) {
        if (review == null || review.getStatus() == null) {
            return true;
        }
        if (review.getStatus() != DocumentStatus.VALID && review.getStatus() != DocumentStatus.REJECTED) {
            return reject(context, "status", "O status da revisão deve ser VALID ou REJECTED");
        }
        if (review.getStatus() == DocumentStatus.REJECTED
                && (review.getObservation() == null || review.getObservation().isBlank())) {
            return reject(context, "observation", "A observação é obrigatória na rejeição");
        }
        return true;
    }

    // Aponta o erro para o campo, para que ele apareça em "fields" no ApiError
    private boolean reject(ConstraintValidatorContext context, String field, String message) {
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(message)
                .addPropertyNode(field)
                .addConstraintViolation();
        return false;
    }
}
