package com.gestao.homologacao.dto;


import com.gestao.homologacao.validation.Cpf;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter @Setter
public class PartnerEmployeeRequestDTO {

    @NotBlank(message = "O nome é obrigatorio")
    @Size(max = 255, message = "O nome deve ter no máximo 255 caracteres")
    private String name;

    @NotBlank(message = "O CPF é obrigatorio")
    @Cpf
    private String cpf;

    @NotBlank(message = "O cargo é obrigatório")
    @Size(max = 255, message = "O cargo deve ter no máximo 255 caracteres")
    private String position;


}
