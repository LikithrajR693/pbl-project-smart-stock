-- SmartStock 2.0 - Migration 001: core master data
-- Target: MySQL 8.0.16+ (CHECK constraints are enforced from 8.0.16)
-- Tables: users, stores, store_users, product_categories, suppliers, products
--
-- Conventions
--   * Every business table carries store_id (multi-store data isolation).
--   * Money: DECIMAL(12,2). Quantities: DECIMAL(14,3) (supports kg / litre).
--   * Timestamps are stored in UTC by the application.
--   * Nothing is physically deleted by the application: rows are deactivated
--     (is_active = 0). Foreign keys therefore use RESTRICT, never CASCADE,
--     so history cannot be wiped by accident.

CREATE DATABASE IF NOT EXISTS smartstock
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

USE smartstock;

-- ---------------------------------------------------------------------------
-- users: login accounts. A user's role is per store (see store_users).
-- ---------------------------------------------------------------------------
CREATE TABLE users (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    email          VARCHAR(254)    NOT NULL,
    password_hash  VARCHAR(255)    NOT NULL,  -- bcrypt/argon2 hash, never plain text
    full_name      VARCHAR(120)    NOT NULL,
    phone          VARCHAR(20)     NULL,
    is_active      TINYINT(1)      NOT NULL DEFAULT 1,
    last_login_at  DATETIME        NULL,
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_email (email),        -- collation is case-insensitive
    CONSTRAINT chk_users_email_nonempty CHECK (CHAR_LENGTH(TRIM(email)) > 0),
    CONSTRAINT chk_users_active CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- stores: one row per shop. Location columns are used later for
-- location-aware market prices, weather and festival calendars.
-- ---------------------------------------------------------------------------
CREATE TABLE stores (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    name           VARCHAR(150)    NOT NULL,
    address_line   VARCHAR(255)    NULL,
    city           VARCHAR(100)    NULL,
    district       VARCHAR(100)    NULL,
    state          VARCHAR(100)    NULL,
    postal_code    VARCHAR(12)     NULL,
    country        VARCHAR(60)     NOT NULL DEFAULT 'India',
    latitude       DECIMAL(9,6)    NULL,
    longitude      DECIMAL(9,6)    NULL,
    timezone       VARCHAR(50)     NOT NULL DEFAULT 'Asia/Kolkata',
    currency_code  CHAR(3)         NOT NULL DEFAULT 'INR',
    is_active      TINYINT(1)      NOT NULL DEFAULT 1,
    created_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT chk_stores_latitude  CHECK (latitude  IS NULL OR latitude  BETWEEN -90  AND 90),
    CONSTRAINT chk_stores_longitude CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180),
    CONSTRAINT chk_stores_active    CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- store_users: membership + role of a user inside a store.
-- Authorization (OWNER / MANAGER / CASHIER) is decided here, per store.
-- ---------------------------------------------------------------------------
CREATE TABLE store_users (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id    BIGINT UNSIGNED NOT NULL,
    user_id     BIGINT UNSIGNED NOT NULL,
    role        ENUM('OWNER','MANAGER','CASHIER') NOT NULL,
    is_active   TINYINT(1)      NOT NULL DEFAULT 1,
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_store_users_store_user (store_id, user_id),  -- one role per user per store
    KEY idx_store_users_user (user_id),
    CONSTRAINT fk_store_users_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_store_users_user  FOREIGN KEY (user_id)  REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_store_users_active CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- product_categories: per-store category list (Rice, Oil, Dairy, ...).
-- UNIQUE (id, store_id) lets products reference it with a composite foreign
-- key, so a product can never point at another store's category.
-- ---------------------------------------------------------------------------
CREATE TABLE product_categories (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id     BIGINT UNSIGNED NOT NULL,
    name         VARCHAR(100)    NOT NULL,
    description  VARCHAR(255)    NULL,
    is_active    TINYINT(1)      NOT NULL DEFAULT 1,
    created_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_categories_store_name (store_id, name),
    UNIQUE KEY uq_categories_id_store (id, store_id),
    CONSTRAINT fk_categories_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_categories_active CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- suppliers: vendors a store buys from. default_lead_time_days is the usual
-- delivery time and feeds stockout and procurement calculations later.
-- ---------------------------------------------------------------------------
CREATE TABLE suppliers (
    id                      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id                BIGINT UNSIGNED NOT NULL,
    name                    VARCHAR(150)    NOT NULL,
    contact_person          VARCHAR(120)    NULL,
    phone                   VARCHAR(20)     NULL,
    email                   VARCHAR(254)    NULL,
    address                 VARCHAR(255)    NULL,
    default_lead_time_days  SMALLINT UNSIGNED NOT NULL DEFAULT 1,
    notes                   VARCHAR(500)    NULL,
    is_active               TINYINT(1)      NOT NULL DEFAULT 1,
    created_at              DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_suppliers_store_name (store_id, name),
    UNIQUE KEY uq_suppliers_id_store (id, store_id),
    CONSTRAINT fk_suppliers_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_suppliers_lead_time CHECK (default_lead_time_days <= 365),
    CONSTRAINT chk_suppliers_active    CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- products: catalogue of items a store sells.
-- purchase_price / selling_price are the CURRENT default prices. The actual
-- cost of stock already bought is kept per batch in a later migration, so
-- changing a price here never rewrites history.
-- ---------------------------------------------------------------------------
CREATE TABLE products (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id         BIGINT UNSIGNED NOT NULL,
    category_id      BIGINT UNSIGNED NULL,
    supplier_id      BIGINT UNSIGNED NULL,   -- preferred supplier
    name             VARCHAR(150)    NOT NULL,
    sku              VARCHAR(64)     NOT NULL,
    unit             VARCHAR(20)     NOT NULL,  -- kg, g, litre, ml, piece, packet, ...
    purchase_price   DECIMAL(12,2)   NOT NULL DEFAULT 0.00,
    selling_price    DECIMAL(12,2)   NOT NULL DEFAULT 0.00,
    min_stock_level  DECIMAL(14,3)   NOT NULL DEFAULT 0.000,
    lead_time_days   SMALLINT UNSIGNED NULL,   -- overrides the supplier default when set
    is_active        TINYINT(1)      NOT NULL DEFAULT 1,
    created_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_products_store_sku (store_id, sku),
    UNIQUE KEY uq_products_id_store (id, store_id),
    KEY idx_products_store_name (store_id, name),
    KEY idx_products_category (category_id, store_id),
    KEY idx_products_supplier (supplier_id, store_id),
    CONSTRAINT fk_products_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- Composite keys: category and supplier must belong to the SAME store.
    -- When category_id / supplier_id is NULL the check is skipped.
    CONSTRAINT fk_products_category FOREIGN KEY (category_id, store_id)
        REFERENCES product_categories (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_products_supplier FOREIGN KEY (supplier_id, store_id)
        REFERENCES suppliers (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_products_purchase_price CHECK (purchase_price  >= 0),
    CONSTRAINT chk_products_selling_price  CHECK (selling_price   >= 0),
    CONSTRAINT chk_products_min_stock      CHECK (min_stock_level >= 0),
    CONSTRAINT chk_products_lead_time      CHECK (lead_time_days IS NULL OR lead_time_days <= 365),
    CONSTRAINT chk_products_sku_nonempty   CHECK (CHAR_LENGTH(TRIM(sku)) > 0),
    CONSTRAINT chk_products_active         CHECK (is_active IN (0, 1))
) ENGINE=InnoDB;
