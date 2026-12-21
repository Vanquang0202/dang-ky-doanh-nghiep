package vn.dkdn.officer.forms.exception;

public class FormException extends RuntimeException {
    private final int status;
    private final String code;

    public FormException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    public static FormException missing() {
        return new FormException(404, "NOT_FOUND", "Không tìm thấy thủ tục hoặc phiên bản.");
    }

    public static FormException invalid(String message) {
        return new FormException(422, "VALIDATION_FAILED", message);
    }
}
