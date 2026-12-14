package vn.edu.uit.edulens;

import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.edu.uit.edulens.entity.User;
import vn.edu.uit.edulens.entity.enums.Role;
import vn.edu.uit.edulens.security.CustomUserDetails;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

public final class AdminPrincipalFixture {
    public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private AdminPrincipalFixture() {}

    public static RequestPostProcessor adminPrincipal() {
        return user(new CustomUserDetails(User.builder().id(ADMIN_ID).email("admin-test@example.invalid")
                .role(Role.ROLE_ADMIN).passwordHash("unused").build()));
    }
}
