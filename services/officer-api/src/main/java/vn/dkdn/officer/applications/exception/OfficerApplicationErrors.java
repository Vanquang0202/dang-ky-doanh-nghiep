package vn.dkdn.officer.applications.exception;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(basePackages = "vn.dkdn.officer.applications.controller")
public class OfficerApplicationErrors {
    public static class Failure extends RuntimeException {
        private final int status;
        private final String code;

        public Failure(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }

        public int status() { return status; }
        public String code() { return code; }
    }

    @ExceptionHandler(Failure.class)
    ResponseEntity<?> failure(Failure error) {
        return ResponseEntity.status(error.status())
                .body(Map.of("code", error.code(), "message", error.getMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalidParameter(MethodArgumentTypeMismatchException error) {
        String code = switch (error.getName()) {
            case "limit" -> "INVALID_PAGE";
            case "round" -> "INVALID_ROUND";
            default -> "INVALID_ID";
        };
        return ResponseEntity.badRequest()
                .body(Map.of("code", code, "message", "Tham số không hợp lệ."));
    }
}
