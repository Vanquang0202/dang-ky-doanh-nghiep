package vn.dkdn.citizen.applications.exception;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "vn.dkdn.citizen.applications.controller")
public class ApplicationErrors {
    @ExceptionHandler(ApplicationException.class)
    ResponseEntity<?> application(ApplicationException error) {
        if (!error.errors().isEmpty())
            return ResponseEntity.status(error.status())
                    .body(Map.of("code", error.code(), "message", error.getMessage(), "errors", error.errors()));
        return ResponseEntity.status(error.status())
                .body(Map.of("code", error.code(), "message", error.getMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalidId() {
        return ResponseEntity.badRequest().body(Map.of("code", "INVALID_ID", "message", "ID không hợp lệ."));
    }
}
