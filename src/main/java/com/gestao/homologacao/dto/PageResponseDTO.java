package com.gestao.homologacao.dto;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Formato estável das respostas paginadas, independente das classes internas do Spring Data.
 */
public record PageResponseDTO<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static <T> PageResponseDTO<T> from(Page<T> source) {
        return new PageResponseDTO<>(source.getContent(), source.getNumber(), source.getSize(),
                source.getTotalElements(), source.getTotalPages());
    }
}
