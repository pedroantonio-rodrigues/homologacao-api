package com.gestao.homologacao.controllers;


import com.gestao.homologacao.dto.DocumentDownload;
import com.gestao.homologacao.dto.DocumentResponseDTO;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.services.DocumentService;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/documents")
@CrossOrigin(origins = "http://localhost:5173")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    // Sobe um arquivo "Documento" e o vincula a um funcionário
    @PostMapping("/upload")
    public ResponseEntity<DocumentResponseDTO> upload(
            @RequestParam Long employeeId,
            @RequestParam Long typeId,
            @RequestParam("file") MultipartFile file) {
        DocumentResponseDTO response = documentService.uploadDocument(employeeId, typeId, file);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // Lista todos os documentos de um funcionário específico
    @GetMapping("/employee/{employeeId}")
    public ResponseEntity<List<DocumentResponseDTO>> getByEmployee(@PathVariable Long employeeId) {
        return ResponseEntity.ok(documentService.getDocumentsByEmployee(employeeId));
    }

    // Atualiza o status e dispara a verificação de homologação
    @PatchMapping("/{id}/status")
    public ResponseEntity<DocumentResponseDTO> updateStatus(
            @PathVariable Long id,
            @RequestParam(name = "status") DocumentStatus status,
            @RequestParam(required = false) String observation) {
        return ResponseEntity.ok(documentService.updateStatus(id, status, observation));
    }

    // Remove um documento (e seu arquivo físico)
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        documentService.deleteDocument(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/download/{id}")
    public ResponseEntity<Resource> downloadFile(@PathVariable Long id) {
        DocumentDownload download = documentService.loadDocumentForDownload(id);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                // faz o navegador tentar abrir o arquivo (ex: PDF) em vez de só baixar
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + download.fileName() + "\"")
                .body(download.resource());
    }
}
