-- Reverse:
-- DROP TABLE IF EXISTS omega_rag.legal_fact_evidence;
-- DROP TABLE IF EXISTS omega_rag.legal_evidence;
-- DROP TABLE IF EXISTS omega_rag.legal_facts;

-- L5 (F3): Matriz Hechos-Pruebas con aislamiento (tenant_id, expediente_id) y bloqueo optimista (version)
CREATE TABLE IF NOT EXISTS omega_rag.legal_facts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    expediente_id UUID NOT NULL,
    fact_order INTEGER NOT NULL DEFAULT 1,
    statement TEXT NOT NULL,
    event_date DATE,
    disputed BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT'
        CONSTRAINT chk_legal_facts_status CHECK (status IN ('DRAFT', 'VERIFIED', 'DISPUTED')),
    version BIGINT NOT NULL DEFAULT 0,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_legal_facts_expediente
        FOREIGN KEY (tenant_id, expediente_id)
        REFERENCES omega_rag.expedientes (tenant_id, id)
        ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_legal_facts_tenant_case
    ON omega_rag.legal_facts (tenant_id, expediente_id, fact_order ASC, created_at ASC);

CREATE TABLE IF NOT EXISTS omega_rag.legal_evidence (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    expediente_id UUID NOT NULL,
    document_id UUID,
    title VARCHAR(255) NOT NULL,
    evidence_type VARCHAR(32) NOT NULL
        CONSTRAINT chk_legal_evidence_type CHECK (
            evidence_type IN (
                'DOCUMENTO_PUBLICO',
                'DOCUMENTO_PRIVADO',
                'MENSAJE_DIGITAL',
                'CORREO',
                'AUDIO_VIDEO',
                'TESTIMONIO',
                'PERITAJE',
                'OTRO'
            )
        ),
    page_ref VARCHAR(64),
    authenticity_note TEXT,
    version BIGINT NOT NULL DEFAULT 0,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_legal_evidence_expediente
        FOREIGN KEY (tenant_id, expediente_id)
        REFERENCES omega_rag.expedientes (tenant_id, id)
        ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_legal_evidence_tenant_case
    ON omega_rag.legal_evidence (tenant_id, expediente_id, created_at ASC);

CREATE TABLE IF NOT EXISTS omega_rag.legal_fact_evidence (
    tenant_id UUID NOT NULL,
    expediente_id UUID NOT NULL,
    fact_id UUID NOT NULL REFERENCES omega_rag.legal_facts (id) ON DELETE CASCADE,
    evidence_id UUID NOT NULL REFERENCES omega_rag.legal_evidence (id) ON DELETE CASCADE,
    relation_note VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, expediente_id, fact_id, evidence_id),
    CONSTRAINT fk_legal_fact_evidence_expediente
        FOREIGN KEY (tenant_id, expediente_id)
        REFERENCES omega_rag.expedientes (tenant_id, id)
        ON DELETE CASCADE
);
