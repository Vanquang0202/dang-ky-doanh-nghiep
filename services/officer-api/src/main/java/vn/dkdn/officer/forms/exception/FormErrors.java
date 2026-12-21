package vn.dkdn.officer.forms.exception;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "vn.dkdn.officer.forms.controller")
public class FormErrors {
    @ExceptionHandler(FormException.class)
    ResponseEntity<?> handle(FormException ex) {
        return ResponseEntity.status(ex.status()).body(Map.of("code", ex.code(), "message", ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalidId() {
        return ResponseEntity.badRequest().body(Map.of("code", "INVALID_ID", "message", "Mã không hợp lệ."));
    }
}
