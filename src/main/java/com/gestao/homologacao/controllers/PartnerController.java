package com.gestao.homologacao.controllers;

import com.gestao.homologacao.dto.PageResponseDTO;
import com.gestao.homologacao.dto.PartnerRequestDTO;
import com.gestao.homologacao.dto.PartnerResponseDTO;
import com.gestao.homologacao.services.PartnerService;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/partners")
public class PartnerController {

    private final PartnerService partnerService;

    public PartnerController(PartnerService partnerService) {
        this.partnerService = partnerService;
    }

    @GetMapping
    public PageResponseDTO<PartnerResponseDTO> list(
            @ParameterObject @PageableDefault(size = 20, sort = "id") Pageable pageable) {
        return partnerService.list(pageable);
    }

    @PostMapping
    public PartnerResponseDTO create(@RequestBody @Valid PartnerRequestDTO dto) {
        return partnerService.create(dto);
    }
}
