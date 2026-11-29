package com.gestao.homologacao.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

// Entrada sem id: qualquer id enviado pelo cliente e ignorado e nunca sobrescreve registros
@Getter @Setter
public class DocumentTypeRequestDTO {

    @NotBlank(message = "O nome do tipo de documento é obrigatório")
    @Size(max = 255, message = "O nome deve ter no máximo 255 caracteres")
    private String name;

    @NotNull(message = "A obrigatoriedade do documento deve ser informada")
    private Boolean required;

}
