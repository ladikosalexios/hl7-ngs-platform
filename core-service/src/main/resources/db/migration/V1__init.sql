CREATE TABLE patients (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    mrn VARCHAR(64) NOT NULL,
    issuing_authority VARCHAR(64) NOT NULL,
    given_name VARCHAR(128) NOT NULL,
    family_name VARCHAR(128) NOT NULL,
    date_of_birth DATE,
    sex VARCHAR(32),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_patients_mrn_issuing_authority UNIQUE (mrn, issuing_authority)
);

CREATE TABLE genetic_test_orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id UUID NOT NULL REFERENCES patients(id) ON DELETE RESTRICT,
    placer_order_number VARCHAR(64) NOT NULL,
    filler_order_number VARCHAR(64),
    test_code VARCHAR(64) NOT NULL,
    test_name VARCHAR(255) NOT NULL,
    specimen_type VARCHAR(64),
    clinical_indication_icd10 VARCHAR(32),
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_genetic_test_orders_placer_order_number UNIQUE (placer_order_number),
    CONSTRAINT chk_genetic_test_orders_status CHECK (
        status IN ('ORDERED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')
    )
);

CREATE INDEX idx_genetic_test_orders_patient_id
    ON genetic_test_orders (patient_id, created_at DESC);

CREATE TABLE hl7_message_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    message_control_id VARCHAR(64) NOT NULL,
    message_type VARCHAR(32) NOT NULL,
    direction VARCHAR(8) NOT NULL,
    status VARCHAR(32) NOT NULL,
    ack_code VARCHAR(8),
    error_summary VARCHAR(512),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_hl7_message_logs_message_control_id UNIQUE (message_control_id),
    CONSTRAINT chk_hl7_message_logs_direction CHECK (direction IN ('IN', 'OUT'))
);
