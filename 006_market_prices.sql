-- SmartStock 2.0 - Migration 006: market price observations
-- Requires: 001-005 and MySQL 8.0.16+
--
-- Stores wholesale (mandi) price observations. Every row records WHERE it came from.
-- Nothing in this schema is ever filled with made-up prices: rows exist only if an
-- import (official API, uploaded CSV, or a manual entry by a user) put them there.
--
-- Two kinds of rows share one table, separated by store_id:
--   store_id IS NULL   public/official data imported by the system (visible to every store)
--   store_id = N       private data entered by store N (CSV upload or manual entry)
-- A store reads  WHERE store_id IS NULL OR store_id = :its_store.
-- A store can therefore never see, change or pollute another store's private prices,
-- and a private upload can never overwrite the official data.
--
-- Prices are stored exactly as the source reports them, together with the unit
-- (the official AGMARKNET data is Rupees per QUINTAL = 100 kg). Conversion between
-- units is done when analysing, never silently while storing.

USE smartstock;

-- ---------------------------------------------------------------------------
-- market_price_imports: one row per import run (what was read, kept, rejected).
-- ---------------------------------------------------------------------------
CREATE TABLE market_price_imports (
    id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id             BIGINT UNSIGNED NULL,      -- NULL = system import of official data
    source               ENUM('DATA_GOV_IN','CSV_UPLOAD','MANUAL') NOT NULL,
    status               ENUM('RUNNING','SUCCEEDED','PARTIAL','FAILED') NOT NULL DEFAULT 'RUNNING',
    started_at           DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at          DATETIME        NULL,
    file_name            VARCHAR(255)    NULL,      -- uploaded file, if any
    resource_id          VARCHAR(64)     NULL,      -- data.gov.in resource id, if any
    rows_read            INT UNSIGNED    NOT NULL DEFAULT 0,
    rows_inserted        INT UNSIGNED    NOT NULL DEFAULT 0,
    rows_duplicate       INT UNSIGNED    NOT NULL DEFAULT 0,   -- already stored, skipped
    rows_rejected        INT UNSIGNED    NOT NULL DEFAULT 0,   -- failed validation, not stored
    error_summary        VARCHAR(2000)   NULL,
    triggered_by_user_id BIGINT UNSIGNED NULL,      -- NULL = scheduled / system
    PRIMARY KEY (id),
    KEY idx_import_store_started (store_id, started_at),
    KEY idx_import_user (triggered_by_user_id),
    CONSTRAINT fk_import_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_import_user FOREIGN KEY (triggered_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- Uploaded files and manual entries always belong to one store; only the system
    -- imports public data.
    CONSTRAINT chk_import_scope CHECK (
        (source = 'DATA_GOV_IN' AND store_id IS NULL)
        OR (source <> 'DATA_GOV_IN' AND store_id IS NOT NULL)
    ),
    CONSTRAINT chk_import_finished CHECK (
        (status = 'RUNNING' AND finished_at IS NULL)
        OR (status <> 'RUNNING' AND finished_at IS NOT NULL)
    )
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- market_prices: one wholesale price observation.
-- The natural key (where, what, when, from which source) is unique, so importing
-- the same data twice never creates duplicates. scope_store_id turns the nullable
-- store_id into 0 for public rows so the unique key also works for them
-- (MySQL treats NULLs in a unique key as all different).
-- ---------------------------------------------------------------------------
CREATE TABLE market_prices (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id         BIGINT UNSIGNED NULL,
    scope_store_id   BIGINT UNSIGNED GENERATED ALWAYS AS (COALESCE(store_id, 0)) STORED,
    commodity        VARCHAR(80)     NOT NULL,
    variety          VARCHAR(80)     NOT NULL DEFAULT '',
    grade            VARCHAR(40)     NOT NULL DEFAULT '',
    state            VARCHAR(60)     NOT NULL,
    district         VARCHAR(80)     NOT NULL DEFAULT '',
    market           VARCHAR(120)    NOT NULL,
    observation_date DATE            NOT NULL,   -- the day the price was reported for
    min_price        DECIMAL(12,2)   NOT NULL,
    max_price        DECIMAL(12,2)   NOT NULL,
    modal_price      DECIMAL(12,2)   NOT NULL,   -- the most common price that day
    unit             ENUM('QUINTAL','KG','TONNE') NOT NULL DEFAULT 'QUINTAL',
    currency         CHAR(3)         NOT NULL DEFAULT 'INR',
    source           ENUM('DATA_GOV_IN','CSV_UPLOAD','MANUAL') NOT NULL,
    source_detail    VARCHAR(255)    NULL,       -- e.g. resource id, or where the owner got the file
    import_id        BIGINT UNSIGNED NOT NULL,
    retrieved_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,  -- when WE stored it (UTC)
    PRIMARY KEY (id),
    UNIQUE KEY uq_market_price (scope_store_id, source, state, district, market,
                                commodity, variety, grade, observation_date),
    KEY idx_mp_commodity_date (commodity, observation_date),
    KEY idx_mp_scope_commodity (scope_store_id, commodity, state, market, observation_date),
    KEY idx_mp_import (import_id),
    KEY idx_mp_store (store_id),
    CONSTRAINT fk_mp_store  FOREIGN KEY (store_id)  REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_mp_import FOREIGN KEY (import_id) REFERENCES market_price_imports (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_mp_prices CHECK (
        min_price > 0 AND max_price > 0 AND modal_price > 0
        AND min_price <= max_price
        AND modal_price >= min_price AND modal_price <= max_price
    ),
    CONSTRAINT chk_mp_names CHECK (
        CHAR_LENGTH(TRIM(commodity)) > 0 AND CHAR_LENGTH(TRIM(state)) > 0
        AND CHAR_LENGTH(TRIM(market)) > 0
    ),
    -- Official rows are public; uploads and manual entries are private to one store.
    CONSTRAINT chk_mp_scope CHECK (
        (source = 'DATA_GOV_IN' AND store_id IS NULL)
        OR (source <> 'DATA_GOV_IN' AND store_id IS NOT NULL)
    ),
    -- Uploaded or hand-entered prices must say where they came from.
    CONSTRAINT chk_mp_provenance CHECK (
        source = 'DATA_GOV_IN'
        OR (source_detail IS NOT NULL AND CHAR_LENGTH(TRIM(source_detail)) > 0)
    )
) ENGINE=InnoDB;
