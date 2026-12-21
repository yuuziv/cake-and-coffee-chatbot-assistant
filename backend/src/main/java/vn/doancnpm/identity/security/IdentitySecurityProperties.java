package vn.doancnpm.identity.security;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated @ConfigurationProperties("identity.security")
public record IdentitySecurityProperties(
    @DefaultValue("5") @Min(1) int loginMaxAttempts,
    @DefaultValue("50") @Min(1) int addressMaxAttempts,
    @DefaultValue("600") @Min(1) long windowSeconds,
    @DefaultValue("10000") @Min(2) int maxBuckets,
    @DefaultValue("3600") @Min(1) long verificationTtlSeconds,
    @DefaultValue("900") @Min(1) long resetTtlSeconds
) {}
