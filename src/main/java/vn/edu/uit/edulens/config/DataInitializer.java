package vn.edu.uit.edulens.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.entity.enums.UserStatus;
import vn.edu.uit.edulens.repository.UserRepository;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final DemoDataSeeder demoDataSeeder;

    @Value("${app.demo.admin-password:}")
    private String adminPassword = "";

    @Value("${app.demo.require-configured-passwords:false}")
    private boolean requireConfiguredPasswords;

    @Override
    public void run(String... args) {
        if (userRepository.countByRole(Role.ROLE_ADMIN) == 0) {
            if (requireConfiguredPasswords && adminPassword.isBlank()) {
                throw new IllegalStateException("Set DEMO_ADMIN_PASSWORD before bootstrapping the administrator");
            }
            String bootstrapPassword = adminPassword.isBlank() ? "Admin@123" : adminPassword;
            User admin = User.builder()
                    .email("admin@uit.edu.vn")
                    .fullName("Quản trị viên Hệ thống")
                    .phone("0900000000")
                    .passwordHash(passwordEncoder.encode(bootstrapPassword))
                    .role(Role.ROLE_ADMIN)
                    .status(UserStatus.ACTIVE)
                    .build();

            userRepository.save(admin);
            log.info("Initialized administrator account: {}", admin.getEmail());
        }

        demoDataSeeder.seed();
    }
}
