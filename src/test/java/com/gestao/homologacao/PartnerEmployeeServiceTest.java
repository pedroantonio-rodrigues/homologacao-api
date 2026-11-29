package com.gestao.homologacao;

import com.gestao.homologacao.entities.Document;
import com.gestao.homologacao.entities.DocumentType;
import com.gestao.homologacao.entities.PartnerEmployee;
import com.gestao.homologacao.enums.DocumentStatus;
import com.gestao.homologacao.enums.EmployeeStatus;
import com.gestao.homologacao.repositories.DocumentRepository;
import com.gestao.homologacao.repositories.DocumentTypeRepository;
import com.gestao.homologacao.repositories.PartnerEmployeeRepository;
import com.gestao.homologacao.services.PartnerEmployeeService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
public class PartnerEmployeeServiceTest {

    @Autowired
    private PartnerEmployeeService partnerEmployeeService;

    @Autowired
    private PartnerEmployeeRepository partnerEmployeeRepository;

    @Autowired
    private DocumentTypeRepository documentTypeRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Test
    public void deveHomologarFuncionarioQuandoTodosDocumentosObrigatoriosEstiveremValidos() {
        // 1. Configurar Cenário: Criar tipos de documentos obrigatórios
        DocumentType docType1 = new DocumentType();
        docType1.setName("RG");
        docType1.setRequired(true);
        documentTypeRepository.save(docType1);

        DocumentType docType2 = new DocumentType();
        docType2.setName("CPF");
        docType2.setRequired(true);
        documentTypeRepository.save(docType2);

        // 2. Criar Funcionário
        PartnerEmployee employee = new PartnerEmployee();
        employee.setName("João da Silva");
        employee.setCpf("12345678900");
        employee.setStatus(EmployeeStatus.PENDING_DOCUMENTS);
        employee.setDocuments(new ArrayList<>());
        employee = partnerEmployeeRepository.save(employee);

        // 3. Adicionar Documentos ao Funcionário (Ainda não validados)
        Document doc1 = new Document();
        doc1.setDocumentType(docType1);
        doc1.setEmployee(employee);
        doc1.setStatus(DocumentStatus.VALID); // Já simulamos como validado pelo admin
        doc1.setUploadDate(LocalDateTime.now());
        doc1.setFilePath("arquivo1.pdf");
        documentRepository.save(doc1);

        Document doc2 = new Document();
        doc2.setDocumentType(docType2);
        doc2.setEmployee(employee);
        doc2.setStatus(DocumentStatus.VALID); // Já simulamos como validado pelo admin
        doc2.setUploadDate(LocalDateTime.now());
        doc2.setFilePath("arquivo2.pdf");
        documentRepository.save(doc2);

        // Atualiza a lista de documentos do funcionário na memória (necessário em testes transacionais)
        employee.getDocuments().add(doc1);
        employee.getDocuments().add(doc2);


        // 4. Executar a Lógica de Homologação
        partnerEmployeeService.checkHomologation(employee.getId());

        // 5. Verificar Resultado
        PartnerEmployee updatedEmployee = partnerEmployeeRepository.findById(employee.getId()).orElseThrow();
        Assertions.assertEquals(EmployeeStatus.HOMOLOGATED, updatedEmployee.getStatus());
        Assertions.assertNotNull(updatedEmployee.getObservation());
        Assertions.assertTrue(updatedEmployee.getObservation().contains("Homologação automatica"));
    }

    @Test
    public void naoDeveHomologarSeFaltarDocumento() {
        // 1. Configurar Cenário: 2 Obrigatórios
        DocumentType docType1 = new DocumentType();
        docType1.setName("RG");
        docType1.setRequired(true);
        documentTypeRepository.save(docType1);

        DocumentType docType2 = new DocumentType();
        docType2.setName("CPF");
        docType2.setRequired(true);
        documentTypeRepository.save(docType2);

        // 2. Criar Funcionário
        PartnerEmployee employee = new PartnerEmployee();
        employee.setName("Maria Souza");
        employee.setStatus(EmployeeStatus.PENDING_DOCUMENTS);
        employee.setDocuments(new ArrayList<>());
        employee = partnerEmployeeRepository.save(employee);

        // 3. Adicionar APENAS UM documento
        Document doc1 = new Document();
        doc1.setDocumentType(docType1); // Só RG
        doc1.setEmployee(employee);
        doc1.setStatus(DocumentStatus.VALID);
        doc1.setFilePath("arquivo1.pdf");
        documentRepository.save(doc1);
        
        employee.getDocuments().add(doc1);

        // 4. Executar
        partnerEmployeeService.checkHomologation(employee.getId());

        // 5. Verificar (Deve continuar pendente)
        PartnerEmployee updatedEmployee = partnerEmployeeRepository.findById(employee.getId()).orElseThrow();
        Assertions.assertEquals(EmployeeStatus.PENDING_DOCUMENTS, updatedEmployee.getStatus());
    }
}
