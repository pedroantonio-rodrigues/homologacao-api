package com.gestao.homologacao.services;

import com.gestao.homologacao.exceptions.InvalidRequestException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;

/** Validação comum dos pedidos de paginação recebidos pela API. */
final class PageRequests {

    private PageRequests() {
    }

    /**
     * Aceita ordenação somente pelos campos informados e acrescenta o id como desempate,
     * para que a divisão em páginas seja estável.
     */
    static Pageable validate(Pageable pageable, List<String> sortableFields) {
        for (Sort.Order order : pageable.getSort()) {
            if (!sortableFields.contains(order.getProperty())) {
                throw new InvalidRequestException("Campo de ordenação inválido. Campos aceitos: "
                        + String.join(", ", sortableFields));
            }
        }
        if (pageable.getOffset() > Integer.MAX_VALUE) {
            throw new InvalidRequestException("Número de página fora do limite permitido");
        }

        Sort sort = pageable.getSort();
        if (sort.getOrderFor("id") == null) {
            sort = sort.and(Sort.by("id"));
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }
}
