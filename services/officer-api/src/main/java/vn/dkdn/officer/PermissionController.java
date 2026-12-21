package vn.dkdn.officer;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@EnableMethodSecurity
public class PermissionController {
    @GetMapping("/api/v1/me/permissions/form-manager")
    @PreAuthorize("hasRole('FORM_MANAGER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void checkFormManager() {
    }
}
