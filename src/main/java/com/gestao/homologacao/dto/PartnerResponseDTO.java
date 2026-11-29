package com.gestao.homologacao.dto;

import com.gestao.homologacao.enums.PartnerStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter @Setter
public class PartnerResponseDTO {

    private Long id;
    private String companyName;
    private String cnpj;
    private PartnerStatus partnerStatus;
    private LocalDateTime createdAt;

}
