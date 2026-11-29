-- SmartStock 2.0 - Migration 004: supplier prices and purchasing support
-- Requires: 001, 002, 003 and MySQL 8.0.16+
--
-- Changes
--   stores             + purchase_order_sequence, receipt_sequence
--                        Per-store counters for PO-000001 / GR-000001 style numbers
--                        (same technique as invoice_sequence in migration 003).
--   purchase_orders    + idempotency_key (unique per store)
--   purchase_receipts  + idempotency_key (unique per store)
--                        Stops a double-clicked or retried request from creating the same
--                        order, or from adding the same delivery to stock twice.
--   supplier_prices    NEW. Append-only history of the prices a supplier quotes per product.
--                        The current price is the newest row whose effective_date has arrived.
--                        Rows are never edited, so price trends stay available for the
--                        procurement engine later.

USE smartstock;

ALTER TABLE stores
    ADD COLUMN purchase_order_sequence BIGINT UNSIGNED NOT NULL DEFAULT 0 AFTER invoice_sequence,
    ADD COLUMN receipt_sequence        BIGINT UNSIGNED NOT NULL DEFAULT 0 AFTER purchase_order_sequence;

ALTER TABLE purchase_orders
    ADD COLUMN idempotency_key VARCHAR(64) NULL AFTER po_number,
    ADD UNIQUE KEY uq_po_store_idempotency (store_id, idempotency_key);   -- NULLs allowed

ALTER TABLE purchase_receipts
    ADD COLUMN idempotency_key VARCHAR(64) NULL AFTER receipt_number,
    ADD UNIQUE KEY uq_receipt_store_idempotency (store_id, idempotency_key);

CREATE TABLE supplier_prices (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id            BIGINT UNSIGNED NOT NULL,
    supplier_id         BIGINT UNSIGNED NOT NULL,
    product_id          BIGINT UNSIGNED NOT NULL,
    unit_price          DECIMAL(12,2)   NOT NULL,
    effective_date      DATE            NOT NULL,
    note                VARCHAR(255)    NULL,
    recorded_by_user_id BIGINT UNSIGNED NOT NULL,
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_sp_lookup (store_id, supplier_id, product_id, effective_date, id),
    KEY idx_sp_product (product_id, store_id),
    KEY idx_sp_recorded_by (recorded_by_user_id),
    CONSTRAINT fk_sp_store    FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- Supplier and product must belong to the same store as the price row.
    CONSTRAINT fk_sp_supplier FOREIGN KEY (supplier_id, store_id) REFERENCES suppliers (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_sp_product  FOREIGN KEY (product_id, store_id) REFERENCES products (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_sp_user     FOREIGN KEY (recorded_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_sp_price   CHECK (unit_price >= 0)
) ENGINE=InnoDB;

-- Price history is append-only: a wrong price is corrected by recording a new one.
DELIMITER $$

CREATE TRIGGER trg_supplier_prices_no_update
BEFORE UPDATE ON supplier_prices
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'supplier_prices is append-only: updates are not allowed';
END$$

CREATE TRIGGER trg_supplier_prices_no_delete
BEFORE DELETE ON supplier_prices
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'supplier_prices is append-only: deletes are not allowed';
END$$

DELIMITER ;
