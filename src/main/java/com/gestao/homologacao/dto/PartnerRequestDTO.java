package com.gestao.homologacao.dto;

import com.gestao.homologacao.validation.Cnpj;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

// Somente estes campos são aceitos: id e status são definidos pelo servidor
@Getter @Setter
public class PartnerRequestDTO {

    @NotBlank(message = "A razão social é obrigatória")
    @Size(max = 255, message = "A razão social deve ter no máximo 255 caracteres")
    private String companyName;

    @NotBlank(message = "O CNPJ é obrigatório")
    @Cnpj
    private String cnpj;

}
