package com.gestao.homologacao.dto;

import com.gestao.homologacao.enums.EmployeeStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;

@Getter @Setter
public class EmployeeApprovalRequestDTO {

    @NotNull(message = "O status deve ser informado")
    private EmployeeStatus status;

    @Size(max = 255, message = "A observação deve ter no máximo 255 caracteres")
    private String observation;

}


