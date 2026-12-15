package com.omega.platform.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProductionSecurityStartupValidatorTest {

    private static final String STRONG_JWT = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08";
    private static final String STRONG_INTERNAL = "b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1";
    private static final String STRONG_DB = "strong-prod-db-pass-2026!";

    @Test
    void rejectsDefaultOrWeakSecretsAndInsecureCookieInProd() {
        OmegaProperties defaultJwt = buildProps("omega-dev-local-only-hmac-sha256-secret-key-2026-change-in-prod");
        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(defaultJwt, true, STRONG_DB, STRONG_INTERNAL).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OMEGA_JWT_SECRET");

        OmegaProperties shortJwt = buildProps("short-secret-123");
        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(shortJwt, true, STRONG_DB, STRONG_INTERNAL).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OMEGA_JWT_SECRET");

        OmegaProperties strongJwt = buildProps(STRONG_JWT);
        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(strongJwt, false, STRONG_DB, STRONG_INTERNAL).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OMEGA_COOKIE_SECURE");

        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(strongJwt, true, "omega_" + "dev_secret", STRONG_INTERNAL).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POSTGRES_PASSWORD");

        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(strongJwt, true, "CHANGEME", STRONG_INTERNAL).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("POSTGRES_PASSWORD");

        assertThatThrownBy(() -> new ProductionSecurityStartupValidator(strongJwt, true, STRONG_DB, "short-token").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INTERNAL_SERVICE_TOKEN");

        assertThatCode(() -> new ProductionSecurityStartupValidator(strongJwt, true, STRONG_DB, STRONG_INTERNAL).validate())
                .doesNotThrowAnyException();
    }

    private static OmegaProperties buildProps(String jwtSecret) {
        return new OmegaProperties(
                new OmegaProperties.Security(jwtSecret, 3600, "omega", false, "", STRONG_INTERNAL),
                new OmegaProperties.Ingest("/tmp", 1024, "/tmp"),
                null,
                null,
                null
        );
    }
}
