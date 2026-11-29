package com.gestao.homologacao.services;

import com.gestao.homologacao.exceptions.FileNotFoundException;
import com.gestao.homologacao.exceptions.FileStorageException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

@Service
public class FileStorageService {

    private final Path fileStorageLocation;

    public FileStorageService(@Value("${file.upload-dir:uploads}") String uploadDir) {
        this.fileStorageLocation = Paths.get(uploadDir).toAbsolutePath().normalize();

        try {
            Files.createDirectories(this.fileStorageLocation);
        } catch (Exception ex) {
            throw new FileStorageException("Não foi possível criar o diretório para armazenar os arquivos.", ex);
        }
    }

    public String save(MultipartFile file) {
        // Normaliza o nome do arquivo
        String originalFileName = StringUtils.cleanPath(file.getOriginalFilename());

        try {
            // Verifica se o nome do arquivo contém caracteres inválidos
            if (originalFileName.contains("..")) {
                throw new FileStorageException("Nome de arquivo inválido: " + originalFileName);
            }

            // Gera um nome de arquivo único para evitar colisões
            String fileExtension = "";
            try {
                fileExtension = originalFileName.substring(originalFileName.lastIndexOf("."));
            } catch (Exception e) {
                // Ignora se não houver extensão
            }
            String fileName = UUID.randomUUID().toString() + fileExtension;

            // Copia o arquivo para o local de destino (sobrescrevendo se já existir)
            Path targetLocation = this.fileStorageLocation.resolve(fileName);
            Files.copy(file.getInputStream(), targetLocation, StandardCopyOption.REPLACE_EXISTING);

            return fileName;
        } catch (IOException ex) {
            throw new FileStorageException("Não foi possível armazenar o arquivo " + originalFileName + ". Por favor, tente novamente!", ex);
        }
    }

    public void delete(String fileName) {
        if (fileName == null) {
            return;
        }
        try {
            Path filePath = this.fileStorageLocation.resolve(fileName).normalize();

            // Verificação de segurança (Path Traversal)
            if (!filePath.startsWith(this.fileStorageLocation)) {
                throw new FileStorageException("Caminho de arquivo inválido: " + fileName);
            }

            Files.deleteIfExists(filePath);
        } catch (IOException ex) {
            throw new FileStorageException("Não foi possível remover o arquivo " + fileName, ex);
        }
    }

    public String getContentType(String fileName) {
        try {
            Path filePath = this.fileStorageLocation.resolve(fileName).normalize();
            String contentType = Files.probeContentType(filePath);
            return contentType != null ? contentType : "application/octet-stream";
        } catch (IOException ex) {
            return "application/octet-stream";
        }
    }

    public Resource loadFile(String fileName) {
        try {
            Path filePath = this.fileStorageLocation.resolve(fileName).normalize();
            Resource resource = new UrlResource(filePath.toUri());

            // Verificação de segurança (Path Traversal)
            if (!filePath.startsWith(this.fileStorageLocation)) {
                throw new FileNotFoundException("Arquivo não encontrado: " + fileName);
            }

            if (resource.exists() && resource.isReadable()) {
                return resource;
            } else {
                throw new FileNotFoundException("Arquivo não encontrado: " + fileName);
            }
        } catch (MalformedURLException ex) {
            throw new FileNotFoundException("Arquivo não encontrado: " + fileName, ex);
        }
    }
}
