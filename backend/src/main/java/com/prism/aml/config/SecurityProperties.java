package com.prism.aml.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.List;

@Validated
@ConfigurationProperties("prism.security")
public record SecurityProperties(List<String> corsAllowedOrigins, @Valid @NotNull Jwt jwt) {

    public record Jwt(@NotBlank String secret, @NotNull Duration accessTtl, @NotNull Duration refreshTtl) {
    }
}
