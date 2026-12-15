package com.omega.platform.config;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Guardas fail-closed para despliegues con perfil {@code prod} (NV-A1, NV-A2, NV-B1).
 * No se activa en perfiles {@code dev} ni {@code test}.
 */
@Component
@Profile("prod")
public class ProductionSecurityStartupValidator implements InitializingBean {

    private static final String DEV_DEFAULT_JWT_DIGEST =
            "1319f6dc26e0334664272b5dc5416ccb4d93d5d85cb16039f54a2099f7715922";
    private static final String DEV_DEFAULT_POSTGRES_DIGEST =
            "f0352994c250b6091230d6ad029dcddc6d1f8bcb22528d81ef024573be510e36";
    private static final int MIN_JWT_SECRET_BYTES = 32;
    private static final int MIN_INTERNAL_TOKEN_BYTES = 32;

    private final String jwtSecret;
    private final boolean cookieSecure;
    private final String datasourcePassword;
    private final String internalServiceToken;

    @Autowired
    public ProductionSecurityStartupValidator(
            OmegaProperties properties,
            @Value("${omega.security.session-cookie-secure:false}") boolean cookieSecure,
            @Value("${spring.datasource.password:}") String datasourcePassword,
            @Value("${omega.security.internal-service-token:}") String internalServiceToken
    ) {
        this.jwtSecret = properties != null && properties.security() != null
                ? properties.security().jwtSecret()
                : "";
        this.cookieSecure = cookieSecure;
        this.datasourcePassword = datasourcePassword == null ? "" : datasourcePassword;
        this.internalServiceToken = internalServiceToken == null || internalServiceToken.isBlank()
                ? (properties != null && properties.security() != null ? properties.security().internalServiceToken() : "")
                : internalServiceToken;
    }

    public ProductionSecurityStartupValidator(OmegaProperties properties, boolean cookieSecure) {
        this(
                properties,
                cookieSecure,
                "prod-configured-db-credential-placeholder",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6"
        );
    }

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    public void validate() {
        String trimmedSecret = jwtSecret == null ? "" : jwtSecret.trim();
        if (trimmedSecret.isEmpty()
                || trimmedSecret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES
                || DEV_DEFAULT_JWT_DIGEST.equals(sha256Hex(trimmedSecret))
                || trimmedSecret.toLowerCase(Locale.ROOT).contains("change-in-prod")
                || "changeme".equalsIgnoreCase(trimmedSecret)) {
            throw new IllegalStateException(
                    "Arranque bloqueado en perfil prod (NV-A1): OMEGA_JWT_SECRET debe ser un secreto aleatorio de al menos 32 bytes distinto al valor por defecto.");
        }
        if (!cookieSecure) {
            throw new IllegalStateException(
                    "Arranque bloqueado en perfil prod (NV-A2): OMEGA_COOKIE_SECURE debe ser true en producción.");
        }
        String trimmedDbPassword = datasourcePassword == null ? "" : datasourcePassword.trim();
        if (trimmedDbPassword.isEmpty()
                || DEV_DEFAULT_POSTGRES_DIGEST.equals(sha256Hex(trimmedDbPassword))
                || "changeme".equalsIgnoreCase(trimmedDbPassword)
                || trimmedDbPassword.toLowerCase(Locale.ROOT).contains("change-in-prod")) {
            throw new IllegalStateException(
                    "Arranque bloqueado en perfil prod (NV-A3): POSTGRES_PASSWORD no puede estar vacío ni usar el valor por defecto de desarrollo.");
        }
        String trimmedInternal = internalServiceToken == null ? "" : internalServiceToken.trim();
        if (trimmedInternal.isEmpty()
                || trimmedInternal.getBytes(StandardCharsets.UTF_8).length < MIN_INTERNAL_TOKEN_BYTES
                || trimmedInternal.toLowerCase(Locale.ROOT).contains("change-in-prod")
                || "changeme".equalsIgnoreCase(trimmedInternal)) {
            throw new IllegalStateException(
                    "Arranque bloqueado en perfil prod (NV-A4): INTERNAL_SERVICE_TOKEN debe ser un secreto aleatorio de al menos 32 bytes distinto al valor por defecto.");
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }
}
