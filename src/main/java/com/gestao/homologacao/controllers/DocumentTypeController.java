package com.gestao.homologacao.controllers;

import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.exceptions.ResourceNotFoundException;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/document-types")
public class DocumentTypeController {

    @Autowired
    private DocumentTypeRepository repository;

    @PostMapping
    public ResponseEntity<DocumentType> create(@RequestBody DocumentType documentType){
        DocumentType saved = repository.save(documentType);
        return ResponseEntity.ok(saved);
    }

    @GetMapping
    public ResponseEntity<List<DocumentType>> listAll(){
        return ResponseEntity.ok(repository.findAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<DocumentType> findById(@PathVariable Long id) {
        DocumentType type = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de documento não encontrado com o ID: " + id));
        return ResponseEntity.ok(type);
    }

    @GetMapping("/required")
    public ResponseEntity<List<DocumentType>> getRequiredTypes() {
        List<DocumentType> requiredTypes = repository.findAll().stream()
                .filter(DocumentType::getRequired)
                .collect(Collectors.toList());
        return ResponseEntity.ok(requiredTypes);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        if (!repository.existsById(id)) {
            throw new ResourceNotFoundException("Tipo de documento não encontrado com o ID: " + id);
        }
        repository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
