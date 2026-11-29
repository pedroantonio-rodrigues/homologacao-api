package com.gestao.homologacao.dto;

import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter @Setter
public class EmployeeReactivationRequestDTO {

    @Size(max = 255, message = "A observação deve ter no máximo 255 caracteres")
    private String observation;

}
