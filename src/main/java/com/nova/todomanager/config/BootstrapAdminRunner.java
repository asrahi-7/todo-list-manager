package com.nova.todomanager.config;

import com.nova.todomanager.model.AccountStatus;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Break-glass admin bootstrap from environment variables.
 *
 * When BOOTSTRAP_ADMIN_USERNAME and BOOTSTRAP_ADMIN_PASSWORD are set,
 * that account is guaranteed to exist as an ACTIVE admin. The password
 * is only (re)set when the account is newly created or when
 * BOOTSTRAP_RESET_PASSWORD=true is also set - so normal password
 * changes by the admin are never overwritten on restart. Remove
 * BOOTSTRAP_RESET_PASSWORD after a one-time password reset.
 * No credentials live in code or in the repository.
 */
@Component
public class BootstrapAdminRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${BOOTSTRAP_ADMIN_USERNAME:}")
    private String username;

    @Value("${BOOTSTRAP_ADMIN_PASSWORD:}")
    private String password;

    @Value("${BOOTSTRAP_RESET_PASSWORD:false}")
    private boolean resetPassword;

    public BootstrapAdminRunner(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return;
        }
        String name = username.trim();
        AppUser user = userRepository.findByUsername(name).orElse(null);
        if (user == null) {
            user = new AppUser(name, passwordEncoder.encode(password), name, Role.ADMIN);
            user.setStatus(AccountStatus.ACTIVE);
            userRepository.save(user);
            log.info("Bootstrap admin '{}' created", name);
            return;
        }
        boolean changed = false;
        if (user.getRole() != Role.ADMIN) {
            user.setRole(Role.ADMIN);
            changed = true;
        }
        if (user.getStatus() != AccountStatus.ACTIVE) {
            user.setStatus(AccountStatus.ACTIVE);
            changed = true;
        }
        if (resetPassword) {
            user.setPasswordHash(passwordEncoder.encode(password));
            changed = true;
            log.info("Bootstrap admin '{}' password reset from environment", name);
        }
        if (changed) {
            userRepository.save(user);
            log.info("Bootstrap admin '{}' ensured (ADMIN, ACTIVE)", name);
        }
    }
}
