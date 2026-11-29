package com.gestao.homologacao.dto;

import lombok.Getter;
import lombok.Setter;

@Getter @Setter
public class DocumentTypeResponseDTO {

    private Long id;
    private String name;
    private Boolean required;

}
