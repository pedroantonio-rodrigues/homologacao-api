package com.gestao.homologacao.exceptions;


import com.gestao.homologacao.dto.ApiError;
import io.swagger.v3.oas.annotations.Hidden;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.mapping.PropertyReferenceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;


/**
 * Converte os erros em {@link ApiError}. A classe base cobre os erros do próprio Spring MVC
 * (rota inexistente, método não permitido, parâmetro ausente, corpo ilegível etc.).
 */
@Hidden
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    // Nome diferente de "logger", que já existe na classe base
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
                                                                  HttpHeaders headers, HttpStatusCode status,
                                                                  WebRequest request) {

        List<ApiError.FieldError> fieldErrors = e.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(f -> new ApiError.FieldError(f.getField(), f.getDefaultMessage()))
                .collect(Collectors.toList());

        ApiError error = new ApiError(
                LocalDateTime.now(),
                HttpStatus.BAD_REQUEST.value(),
                "Erro de Validação",
                "Um ou mais campos estão incorretos",
                fieldErrors
        );
        return handleExceptionInternal(e, error, headers, status, request);
    }

    // Erros tratados pela classe base: troca o corpo padrão do Spring por ApiError
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        Object error = body instanceof ApiError ? body : toApiError(e, status);
        if (status.is5xxServerError()) {
            log.error("Erro ao processar a requisição", e);
        }
        return super.handleExceptionInternal(e, error, headers, status, request);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiError> handleResourceNotFound(ResourceNotFoundException e) {
        return build(HttpStatus.NOT_FOUND, "Recurso não encontrado", e.getMessage());
    }

    @ExceptionHandler(FileNotFoundException.class)
    public ResponseEntity<ApiError> handleFileNotFound(FileNotFoundException e) {
        return build(HttpStatus.NOT_FOUND, "Recurso não encontrado", e.getMessage());
    }

    @ExceptionHandler(BlockedActionException.class)
    public ResponseEntity<ApiError> handleBlockedAction(BlockedActionException e) {
        return build(HttpStatus.FORBIDDEN, "Ação Bloqueada", e.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ApiError> handleConflict(ConflictException e) {
        return build(HttpStatus.CONFLICT, "Conflito", e.getMessage());
    }

    // A mensagem do banco não é devolvida: ela expõe SQL, nomes de restrições e dados
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException e) {
        log.warn("Violação de integridade dos dados", e);
        return build(HttpStatus.CONFLICT, "Conflito",
                "A operação conflita com dados já existentes (registro duplicado ou em uso)");
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<ApiError> handleInvalidRequest(InvalidRequestException e) {
        return build(HttpStatus.BAD_REQUEST, "Requisição inválida", e.getMessage());
    }

    @ExceptionHandler(PropertyReferenceException.class)
    public ResponseEntity<ApiError> handlePropertyReference(PropertyReferenceException e) {
        return build(HttpStatus.BAD_REQUEST, "Requisição inválida", "Campo de ordenação inválido");
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiError> handleMultipart(MultipartException e) {
        return build(HttpStatus.BAD_REQUEST, "Requisição inválida",
                "A requisição deve ser um multipart/form-data válido");
    }

    @ExceptionHandler(FileStorageException.class)
    public ResponseEntity<ApiError> handleFileStorage(FileStorageException e) {
        log.error("Falha no armazenamento de arquivos", e);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno no servidor", e.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiError> handlerRuntime(RuntimeException e) {
        log.error("Erro não tratado", e);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno no servidor",
                "Ocorreu um erro inesperado");
    }

    private ResponseEntity<ApiError> build(HttpStatus status, String title, String message) {
        ApiError error = new ApiError(LocalDateTime.now(), status.value(), title, message, null);
        return ResponseEntity.status(status).body(error);
    }

    private ApiError toApiError(Exception e, HttpStatusCode status) {
        String title = switch (status.value()) {
            case 400 -> "Requisição inválida";
            case 404 -> "Recurso não encontrado";
            case 405 -> "Método não permitido";
            case 406 -> "Formato de resposta não suportado";
            case 413 -> "Arquivo muito grande";
            case 415 -> "Tipo de conteúdo não suportado";
            default -> status.is5xxServerError() ? "Erro interno no servidor" : "Erro na requisição";
        };

        String message = switch (status.value()) {
            case 404 -> "Rota não encontrada";
            case 405 -> "O método HTTP não é aceito nesta rota";
            case 413 -> "O arquivo excede o tamanho máximo permitido";
            default -> "Não foi possível processar a requisição";
        };
        if (e instanceof HttpMessageNotReadableException) {
            message = "Corpo da requisição ausente, malformado ou com valor não permitido";
        } else if (e instanceof MethodArgumentTypeMismatchException mismatch) {
            message = "Valor inválido para o parâmetro '" + mismatch.getName() + "'";
        } else if (e instanceof TypeMismatchException) {
            message = "Valor de parâmetro inválido";
        } else if (e instanceof MissingServletRequestParameterException missing) {
            message = "O parâmetro '" + missing.getParameterName() + "' é obrigatório";
        } else if (e instanceof MissingServletRequestPartException missing) {
            message = "O campo '" + missing.getRequestPartName() + "' é obrigatório";
        }

        return new ApiError(LocalDateTime.now(), status.value(), title, message, null);
    }

}
