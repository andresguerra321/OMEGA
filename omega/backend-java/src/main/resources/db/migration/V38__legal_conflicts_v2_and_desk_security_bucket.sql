-- Reverse:
-- DROP TABLE IF EXISTS omega_rag.legal_conflict_certificates;
-- DROP TABLE IF EXISTS omega_rag.legal_workspace_security_settings;
-- DELETE FROM omega_rag.legal_rate_limit_windows WHERE bucket_type LIKE 'DESK_SEC:%';
-- ALTER TABLE omega_rag.legal_rate_limit_windows DROP CONSTRAINT IF EXISTS chk_legal_rate_limit_bucket_type;
-- ALTER TABLE omega_rag.legal_rate_limit_windows
--     ADD CONSTRAINT chk_legal_rate_limit_bucket_type
--     CHECK (bucket_type IN ('UPLOAD', 'QUERY') OR bucket_type ~ '^CONFLICT:[0-9a-f-]{36}$');

-- 1. L2: Permitir bucket DESK_SEC:<uuid> en legal_rate_limit_windows
ALTER TABLE omega_rag.legal_rate_limit_windows
    DROP CONSTRAINT IF EXISTS chk_legal_rate_limit_bucket_type;

ALTER TABLE omega_rag.legal_rate_limit_windows
    ADD CONSTRAINT chk_legal_rate_limit_bucket_type
    CHECK (
        bucket_type IN ('UPLOAD', 'QUERY')
        OR bucket_type ~ '^CONFLICT:[0-9a-f-]{36}$'
        OR bucket_type ~ '^DESK_SEC:[0-9a-f-]{36}$'
    );

-- 2. L4 (W2): Configuración de muralla ética por espacio Legal
CREATE TABLE IF NOT EXISTS omega_rag.legal_workspace_security_settings (
    tenant_id UUID PRIMARY KEY
        REFERENCES omega_rag.tenants (id) ON DELETE CASCADE,
    ethical_wall_hide_restricted BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by UUID,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. L4 (W2): Constancias verificables de verificación de conflicto (CERO término buscado en claro)
CREATE TABLE IF NOT EXISTS omega_rag.legal_conflict_certificates (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL
        REFERENCES omega_rag.tenants (id) ON DELETE CASCADE,
    expediente_id UUID,
    actor_user_id UUID NOT NULL,
    total_matches INTEGER NOT NULL DEFAULT 0,
    accessible_matches INTEGER NOT NULL DEFAULT 0,
    restricted_matches INTEGER NOT NULL DEFAULT 0,
    ethical_wall_applied BOOLEAN NOT NULL DEFAULT FALSE,
    certificate_sha256 CHAR(64) NOT NULL,
    checked_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_legal_conflict_cert_expediente
        FOREIGN KEY (tenant_id, expediente_id)
        REFERENCES omega_rag.expedientes (tenant_id, id)
        ON DELETE SET NULL
);

CREATE INDEX IF NOT EXISTS idx_legal_conflict_certs_tenant_date
    ON omega_rag.legal_conflict_certificates (tenant_id, checked_at DESC);

CREATE INDEX IF NOT EXISTS idx_legal_conflict_certs_tenant_case
    ON omega_rag.legal_conflict_certificates (tenant_id, expediente_id, checked_at DESC);
