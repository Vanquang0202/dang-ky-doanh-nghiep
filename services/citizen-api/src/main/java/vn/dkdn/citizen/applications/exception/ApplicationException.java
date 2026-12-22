package vn.dkdn.citizen.applications.exception;

import java.util.List;

public class ApplicationException extends RuntimeException {
    private final int status;
    private final String code;
    private final List<?> errors;

    public ApplicationException(int status, String code, String message) {
        this(status, code, message, List.of());
    }

    public ApplicationException(int status, String code, String message, List<?> errors) {
        super(message);
        this.status = status;
        this.code = code;
        this.errors = errors;
    }

    public int status() { return status; }
    public String code() { return code; }
    public List<?> errors() { return errors; }
}
