package com.gestao.homologacao.dto;

import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.validation.ValidDocumentReview;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter @Setter
@ValidDocumentReview
public class DocumentReviewRequestDTO {

    @NotNull(message = "O status deve ser informado")
    // "implementation" evita que o Swagger some a esta lista todos os valores do enum
    @Schema(implementation = String.class, allowableValues = {"VALID", "REJECTED"})
    private DocumentStatus status;

    @Size(max = 255, message = "A observação deve ter no máximo 255 caracteres")
    @Schema(description = "Obrigatória (não pode estar em branco) quando o status for REJECTED")
    private String observation;

}
