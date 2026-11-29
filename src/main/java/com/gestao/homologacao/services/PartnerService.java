package com.gestao.homologacao.services;

import com.gestao.homologacao.dto.PageResponseDTO;
import com.gestao.homologacao.dto.PartnerRequestDTO;
import com.gestao.homologacao.dto.PartnerResponseDTO;
import com.gestao.homologacao.entities.Partner;
import com.gestao.homologacao.enums.PartnerStatus;
import com.gestao.homologacao.exceptions.ConflictException;
import com.gestao.homologacao.repositories.PartnerRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PartnerService {

    private static final List<String> SORTABLE_FIELDS =
            List.of("id", "companyName", "cnpj", "partnerStatus", "createdAt");

    private final PartnerRepository partnerRepository;

    public PartnerService(PartnerRepository partnerRepository) {
        this.partnerRepository = partnerRepository;
    }

    @Transactional(readOnly = true)
    public PageResponseDTO<PartnerResponseDTO> list(Pageable pageable) {
        return PageResponseDTO.from(partnerRepository
                .findAll(PageRequests.validate(pageable, SORTABLE_FIELDS))
                .map(this::convertToResponseDTO));
    }

    @Transactional
    public PartnerResponseDTO create(PartnerRequestDTO dto) {
        // Cadastros simultâneos que passem por esta verificação são barrados pelo índice único (409)
        if (partnerRepository.existsByNormalizedCnpj(dto.getCnpj())) {
            throw new ConflictException("Já existe um parceiro cadastrado com este CNPJ");
        }

        Partner partner = new Partner();
        partner.setCompanyName(dto.getCompanyName());
        partner.setCnpj(dto.getCnpj());
        partner.setPartnerStatus(PartnerStatus.PENDING); // definido pelo servidor

        return convertToResponseDTO(partnerRepository.save(partner));
    }

    private PartnerResponseDTO convertToResponseDTO(Partner partner) {
        PartnerResponseDTO dto = new PartnerResponseDTO();
        dto.setId(partner.getId());
        dto.setCompanyName(partner.getCompanyName());
        dto.setCnpj(partner.getCnpj());
        dto.setPartnerStatus(partner.getPartnerStatus());
        dto.setCreatedAt(partner.getCreatedAt());
        return dto;
    }
}
