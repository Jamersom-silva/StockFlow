package com.stockflow.shared.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.Map;

/** Problem Details RFC 9457; não ecoa valores rejeitados, tokens ou stack traces. */
@RestControllerAdvice
public class ApiExceptionHandler {

    private ResponseEntity<ProblemDetail> problem(HttpServletRequest request,int status,String code,String title) {
        var body=ProblemDetail.forStatus(status);
        body.setTitle(title);
        body.setProperty("code",code);
        body.setProperty("requestId",String.valueOf(request.getAttribute("stockflow.requestId")));
        var response=ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).cacheControl(CacheControl.noStore());
        if(status==401) response.header("WWW-Authenticate","Bearer");
        if(status==429) response.header("Retry-After","300");
        return response.body(body);
    }

    @ExceptionHandler(IdentityFailure.class)
    ResponseEntity<ProblemDetail> domain(IdentityFailure ex,HttpServletRequest request) {
        return problem(request,ex.status(),ex.code(),ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException ex,HttpServletRequest request) {
        var result=problem(request,422,"VALIDATION_ERROR","Campos inválidos.");
        result.getBody().setProperty("errors",ex.getBindingResult().getFieldErrors().stream()
                .map(error->Map.of("field",error.getField(),"message","Campo inválido.")).toList());
        return result;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> malformed(Exception ex,HttpServletRequest request) {
        return problem(request,400,"BAD_REQUEST","Requisição inválida.");
    }

    @ExceptionHandler({ConstraintViolationException.class,HandlerMethodValidationException.class})
    ResponseEntity<ProblemDetail> invalidParameter(Exception ex,HttpServletRequest request) {
        return problem(request,422,"VALIDATION_ERROR","Parâmetros inválidos.");
    }

    // Respostas de upload não revelam nomes de arquivo ou diretórios temporários.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> uploadLimit(Exception ex,HttpServletRequest request) {
        return problem(request,413,"PAYLOAD_TOO_LARGE","Imagem ou requisição excede o limite.");
    }
    @ExceptionHandler({MultipartException.class,MissingServletRequestPartException.class})
    ResponseEntity<ProblemDetail> multipart(Exception ex,HttpServletRequest request) {
        return problem(request,400,"BAD_REQUEST","Envie uma parte multipart file válida.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ProblemDetail> media(HttpMediaTypeNotSupportedException ex,HttpServletRequest request) {
        return problem(request,415,"UNSUPPORTED_MEDIA_TYPE","Formato da requisição não suportado.");
    }
}
