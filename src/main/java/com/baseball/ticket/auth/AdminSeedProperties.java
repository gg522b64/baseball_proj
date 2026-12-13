package com.baseball.ticket.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.admin.seed")
public class AdminSeedProperties {

    private final boolean enabled;
    private final String email;
    private final String password;

    public AdminSeedProperties(boolean enabled, String email, String password) {
        this.enabled = enabled;
        this.email = email;
        this.password = password;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getEmail() {
        return email;
    }

    public String getPassword() {
        return password;
    }
}
