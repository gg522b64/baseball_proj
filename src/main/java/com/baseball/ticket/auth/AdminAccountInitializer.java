package com.baseball.ticket.auth;

import java.util.Locale;

import com.baseball.ticket.user.User;
import com.baseball.ticket.user.UserRepository;
import com.baseball.ticket.user.UserRole;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AdminAccountInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminAccountInitializer.class);

    private final AdminSeedProperties properties;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminAccountInitializer(
            AdminSeedProperties properties,
            UserRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        initializeIfEnabled();
    }

    public void initializeIfEnabled() {
        if (!properties.isEnabled()) {
            return;
        }
        String rawEmail = properties.getEmail();
        String rawPassword = properties.getPassword();
        if (rawEmail == null || rawEmail.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalStateException(
                    "app.admin.seed.enabled=true requires non-blank app.admin.seed.email and app.admin.seed.password"
            );
        }

        String normalizedEmail = rawEmail.trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(normalizedEmail)) {
            log.info("Initial ADMIN account already exists. Skipping creation. email={}", normalizedEmail);
            return;
        }

        try {
            User admin = new User(normalizedEmail, passwordEncoder.encode(rawPassword), UserRole.ADMIN);
            userRepository.saveAndFlush(admin);
            log.info("Initial ADMIN account created. email={}", normalizedEmail);
        } catch (DataIntegrityViolationException ex) {
            log.info("Initial ADMIN account created concurrently. Skipping. email={}", normalizedEmail);
        }
    }
}
