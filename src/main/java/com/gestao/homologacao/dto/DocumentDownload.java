package com.gestao.homologacao.dto;

import org.springframework.core.io.Resource;

/**
 * Agrupa os dados necessários para o download de um documento:
 * o recurso físico, o nome original do arquivo e o content-type detectado.
 */
public record DocumentDownload(Resource resource, String fileName, String contentType) {
}
