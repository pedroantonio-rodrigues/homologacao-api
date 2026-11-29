package com.gestao.homologacao.dto;

import com.gestao.homologacao.entities.Document;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;


@Getter @Setter
public class DocumentResponseDTO {

    private Long id;
    private String fileName;
    private String status;
    private String typeName;
    private String observation;
    private LocalDateTime uploadDate;

    public static DocumentResponseDTO from(Document doc) {
        DocumentResponseDTO dto = new DocumentResponseDTO();
        dto.setId(doc.getId());
        dto.setFileName(doc.getFileName());
        dto.setUploadDate(doc.getUploadDate());
        dto.setObservation(doc.getObservation());

        if (doc.getStatus() != null) {
            dto.setStatus(doc.getStatus().toString());
        }
        if (doc.getDocumentType() != null) {
            dto.setTypeName(doc.getDocumentType().getName());
        }
        return dto;
    }
}
