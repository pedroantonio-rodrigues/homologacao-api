package com.gestao.homologacao.controllers;

import com.gestao.homologacao.dto.DocumentTypeRequestDTO;
import com.gestao.homologacao.dto.DocumentTypeResponseDTO;
import com.gestao.homologacao.services.DocumentTypeService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/document-types")
public class DocumentTypeController {

    private final DocumentTypeService service;

    public DocumentTypeController(DocumentTypeService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<DocumentTypeResponseDTO> create(@RequestBody @Valid DocumentTypeRequestDTO dto) {
        DocumentTypeResponseDTO saved = service.create(dto);
        return ResponseEntity.ok(saved);
    }

    @GetMapping
    public ResponseEntity<List<DocumentTypeResponseDTO>> listAll() {
        return ResponseEntity.ok(service.listAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<DocumentTypeResponseDTO> findById(@PathVariable Long id) {
        return ResponseEntity.ok(service.findById(id));
    }

    @GetMapping("/required")
    public ResponseEntity<List<DocumentTypeResponseDTO>> getRequiredTypes() {
        return ResponseEntity.ok(service.getRequiredTypes());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
