package vn.dkdn.citizen;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import vn.dkdn.security.PortalSecurity;

@SpringBootApplication
@EnableScheduling
@Import(PortalSecurity.class)
public class CitizenApplication {
    public static void main(String[] args) {
        SpringApplication.run(CitizenApplication.class, args);
    }
}
