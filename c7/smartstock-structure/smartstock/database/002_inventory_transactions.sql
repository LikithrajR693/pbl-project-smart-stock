-- SmartStock 2.0 - Migration 002: inventory and transaction tables
-- Requires: 001_init_schema.sql, MySQL 8.0.16+
-- Tables (in dependency order): purchase_orders, purchase_order_items,
--   purchase_receipts, stock_batches, sales_invoices, sales_invoice_items,
--   sales_returns, stock_movements
--
-- Design rules
--   * Every table has store_id. Every reference to another store-owned table is a
--     COMPOSITE foreign key that includes store_id, so rows can never point at
--     another store's data.
--   * History is preserved: no ON DELETE CASCADE, invoices/orders are cancelled by
--     status (never deleted), and stock_movements is append-only (triggers).
--   * Current stock of a product = SUM(stock_batches.remaining_quantity).
--     Cost of each batch is kept in stock_batches.unit_cost, so profit uses the
--     cost actually paid, not today's product price.
--   * Money: DECIMAL(12,2) per unit, DECIMAL(14,2) per line/document.
--     Quantities: DECIMAL(14,3).
--   * Received quantity per purchase-order line is derived from stock_batches
--     (not stored twice), so it cannot drift out of sync.

USE smartstock;

-- ---------------------------------------------------------------------------
-- purchase_orders: an order placed with a supplier.
-- Stock is NOT increased here; only goods receipts create stock.
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_orders (
    id                      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id                BIGINT UNSIGNED NOT NULL,
    supplier_id             BIGINT UNSIGNED NOT NULL,
    po_number               VARCHAR(40)     NOT NULL,
    status                  ENUM('DRAFT','ORDERED','PARTIALLY_RECEIVED','RECEIVED','CANCELLED')
                                            NOT NULL DEFAULT 'DRAFT',
    order_date              DATE            NOT NULL,
    expected_delivery_date  DATE            NULL,
    subtotal_amount         DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    tax_amount              DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    total_amount            DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    notes                   VARCHAR(500)    NULL,
    created_by_user_id      BIGINT UNSIGNED NOT NULL,
    created_at              DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_po_store_number (store_id, po_number),
    UNIQUE KEY uq_po_id_store (id, store_id),
    UNIQUE KEY uq_po_id_store_supplier (id, store_id, supplier_id),
    KEY idx_po_store_status (store_id, status),
    KEY idx_po_supplier (supplier_id, store_id),
    KEY idx_po_created_by (created_by_user_id),
    CONSTRAINT fk_po_store    FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_po_supplier FOREIGN KEY (supplier_id, store_id) REFERENCES suppliers (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_po_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_po_amounts   CHECK (subtotal_amount >= 0 AND tax_amount >= 0 AND total_amount >= 0),
    CONSTRAINT chk_po_total     CHECK (total_amount = subtotal_amount + tax_amount),
    CONSTRAINT chk_po_dates     CHECK (expected_delivery_date IS NULL OR expected_delivery_date >= order_date)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- purchase_order_items: lines of a purchase order (one line per product).
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_order_items (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id          BIGINT UNSIGNED NOT NULL,
    purchase_order_id BIGINT UNSIGNED NOT NULL,
    product_id        BIGINT UNSIGNED NOT NULL,
    quantity_ordered  DECIMAL(14,3)   NOT NULL,
    unit_price        DECIMAL(12,2)   NOT NULL,   -- agreed supplier price per unit
    line_total        DECIMAL(14,2)   GENERATED ALWAYS AS (ROUND(quantity_ordered * unit_price, 2)) STORED,
    created_at        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_poi_po_product (purchase_order_id, product_id),
    UNIQUE KEY uq_poi_id_store (id, store_id),
    UNIQUE KEY uq_poi_id_store_product (id, store_id, product_id),
    KEY idx_poi_product (product_id, store_id),
    CONSTRAINT fk_poi_store   FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_poi_po      FOREIGN KEY (purchase_order_id, store_id) REFERENCES purchase_orders (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_poi_product FOREIGN KEY (product_id, store_id) REFERENCES products (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_poi_quantity CHECK (quantity_ordered > 0),
    CONSTRAINT chk_poi_price    CHECK (unit_price >= 0)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- purchase_receipts: one physical delivery (goods receipt). A purchase order
-- can have several receipts (partial deliveries). A receipt may also exist
-- without an order (direct purchase). The products and quantities received are
-- recorded as stock_batches rows that point at the receipt.
-- ---------------------------------------------------------------------------
CREATE TABLE purchase_receipts (
    id                        BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id                  BIGINT UNSIGNED NOT NULL,
    supplier_id               BIGINT UNSIGNED NOT NULL,
    purchase_order_id         BIGINT UNSIGNED NULL,
    receipt_number            VARCHAR(40)     NOT NULL,
    supplier_invoice_number   VARCHAR(60)     NULL,
    received_at               DATETIME        NOT NULL,
    notes                     VARCHAR(500)    NULL,
    received_by_user_id       BIGINT UNSIGNED NOT NULL,
    created_at                DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_receipt_store_number (store_id, receipt_number),
    UNIQUE KEY uq_receipt_id_store (id, store_id),
    KEY idx_receipt_po (purchase_order_id, store_id),
    KEY idx_receipt_supplier (supplier_id, store_id),
    KEY idx_receipt_store_date (store_id, received_at),
    KEY idx_receipt_received_by (received_by_user_id),
    CONSTRAINT fk_receipt_store    FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_receipt_supplier FOREIGN KEY (supplier_id, store_id) REFERENCES suppliers (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- The receipt's supplier must be the same supplier the order was placed with.
    CONSTRAINT fk_receipt_po FOREIGN KEY (purchase_order_id, store_id, supplier_id)
        REFERENCES purchase_orders (id, store_id, supplier_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_receipt_received_by FOREIGN KEY (received_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- stock_batches: each lot of a product that entered stock (opening stock,
-- a purchase receipt, or a positive adjustment). unit_cost is the cost paid
-- for THIS lot and never changes, which keeps profit history correct.
-- remaining_quantity is the only column that changes after creation.
-- ---------------------------------------------------------------------------
CREATE TABLE stock_batches (
    id                     BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id               BIGINT UNSIGNED NOT NULL,
    product_id             BIGINT UNSIGNED NOT NULL,
    source                 ENUM('OPENING','PURCHASE','ADJUSTMENT') NOT NULL,
    purchase_receipt_id    BIGINT UNSIGNED NULL,
    purchase_order_item_id BIGINT UNSIGNED NULL,
    batch_code             VARCHAR(64)     NULL,
    unit_cost              DECIMAL(12,2)   NOT NULL,
    initial_quantity       DECIMAL(14,3)   NOT NULL,
    remaining_quantity     DECIMAL(14,3)   NOT NULL,
    received_at            DATETIME        NOT NULL,
    manufactured_date      DATE            NULL,
    expiry_date            DATE            NULL,
    created_at             DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at             DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_batch_id_store_product (id, store_id, product_id),
    KEY idx_batch_fifo (store_id, product_id, received_at),
    KEY idx_batch_expiry (store_id, product_id, expiry_date),
    KEY idx_batch_receipt (purchase_receipt_id, store_id),
    KEY idx_batch_poitem (purchase_order_item_id, store_id, product_id),
    CONSTRAINT fk_batch_store   FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_batch_product FOREIGN KEY (product_id, store_id) REFERENCES products (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_batch_receipt FOREIGN KEY (purchase_receipt_id, store_id)
        REFERENCES purchase_receipts (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- The order line must be for the same product as the batch.
    CONSTRAINT fk_batch_poitem FOREIGN KEY (purchase_order_item_id, store_id, product_id)
        REFERENCES purchase_order_items (id, store_id, product_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_batch_cost     CHECK (unit_cost >= 0),
    CONSTRAINT chk_batch_initial  CHECK (initial_quantity > 0),
    CONSTRAINT chk_batch_remaining CHECK (remaining_quantity >= 0 AND remaining_quantity <= initial_quantity),
    CONSTRAINT chk_batch_dates    CHECK (expiry_date IS NULL OR manufactured_date IS NULL OR expiry_date >= manufactured_date),
    -- Purchase batches must come from a receipt; other sources must not.
    CONSTRAINT chk_batch_source   CHECK (
        (source = 'PURCHASE' AND purchase_receipt_id IS NOT NULL)
        OR (source <> 'PURCHASE' AND purchase_receipt_id IS NULL AND purchase_order_item_id IS NULL)
    )
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- sales_invoices: a customer bill. Created already confirmed; a mistake is
-- fixed by status = CANCELLED (stock is restored through stock_movements),
-- never by deleting the row.
-- idempotency_key stops a double-clicked/retried request from creating the
-- same invoice (and deducting stock) twice.
-- ---------------------------------------------------------------------------
CREATE TABLE sales_invoices (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id           BIGINT UNSIGNED NOT NULL,
    invoice_number     VARCHAR(40)     NOT NULL,
    idempotency_key    VARCHAR(64)     NULL,
    status             ENUM('CONFIRMED','CANCELLED') NOT NULL DEFAULT 'CONFIRMED',
    invoice_date       DATETIME        NOT NULL,
    customer_name      VARCHAR(120)    NULL,
    customer_phone     VARCHAR(20)     NULL,
    subtotal_amount    DECIMAL(14,2)   NOT NULL,
    discount_amount    DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    tax_amount         DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    total_amount       DECIMAL(14,2)   NOT NULL,
    payment_method     ENUM('CASH','CARD','UPI','CREDIT','OTHER') NOT NULL DEFAULT 'CASH',
    created_by_user_id BIGINT UNSIGNED NOT NULL,
    cancelled_at       DATETIME        NULL,
    cancel_reason      VARCHAR(255)    NULL,
    created_at         DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_invoice_store_number (store_id, invoice_number),
    UNIQUE KEY uq_invoice_store_idempotency (store_id, idempotency_key),  -- NULLs allowed
    UNIQUE KEY uq_invoice_id_store (id, store_id),
    KEY idx_invoice_store_date (store_id, invoice_date),
    KEY idx_invoice_created_by (created_by_user_id),
    CONSTRAINT fk_invoice_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_invoice_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_invoice_amounts   CHECK (subtotal_amount >= 0 AND discount_amount >= 0
                                            AND tax_amount >= 0 AND total_amount >= 0),
    CONSTRAINT chk_invoice_discount  CHECK (discount_amount <= subtotal_amount),
    CONSTRAINT chk_invoice_total     CHECK (total_amount = subtotal_amount - discount_amount + tax_amount),
    CONSTRAINT chk_invoice_cancel    CHECK (
        (status = 'CANCELLED' AND cancelled_at IS NOT NULL)
        OR (status = 'CONFIRMED' AND cancelled_at IS NULL)
    )
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- sales_invoice_items: products on a bill. Name/SKU, selling price and cost of
-- goods sold are copied (snapshotted) so later edits to the product or its
-- price never change a past sale. cost_of_goods_sold is filled by the backend
-- from the batches consumed; the per-batch detail is in stock_movements.
-- ---------------------------------------------------------------------------
CREATE TABLE sales_invoice_items (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id            BIGINT UNSIGNED NOT NULL,
    sales_invoice_id    BIGINT UNSIGNED NOT NULL,
    product_id          BIGINT UNSIGNED NOT NULL,
    product_name        VARCHAR(150)    NOT NULL,
    sku                 VARCHAR(64)     NOT NULL,
    quantity            DECIMAL(14,3)   NOT NULL,
    unit_price          DECIMAL(12,2)   NOT NULL,
    discount_amount     DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    line_total          DECIMAL(14,2)   GENERATED ALWAYS AS (ROUND(quantity * unit_price, 2) - discount_amount) STORED,
    cost_of_goods_sold  DECIMAL(14,2)   NOT NULL DEFAULT 0.00,
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_sii_id_store (id, store_id),
    UNIQUE KEY uq_sii_id_store_invoice (id, store_id, sales_invoice_id),
    KEY idx_sii_invoice (sales_invoice_id, store_id),
    KEY idx_sii_product (product_id, store_id),
    CONSTRAINT fk_sii_store   FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_sii_invoice FOREIGN KEY (sales_invoice_id, store_id) REFERENCES sales_invoices (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_sii_product FOREIGN KEY (product_id, store_id) REFERENCES products (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_sii_quantity CHECK (quantity > 0),
    CONSTRAINT chk_sii_price    CHECK (unit_price >= 0),
    CONSTRAINT chk_sii_discount CHECK (discount_amount >= 0 AND discount_amount <= ROUND(quantity * unit_price, 2)),
    CONSTRAINT chk_sii_cogs     CHECK (cost_of_goods_sold >= 0)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- sales_returns: goods returned by a customer against one invoice line.
-- The backend must check that total returned quantity never exceeds the
-- quantity sold. If restock = 1, a SALES_RETURN stock movement puts the goods
-- back into stock.
-- ---------------------------------------------------------------------------
CREATE TABLE sales_returns (
    id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id             BIGINT UNSIGNED NOT NULL,
    return_number        VARCHAR(40)     NOT NULL,
    sales_invoice_id     BIGINT UNSIGNED NOT NULL,
    sales_invoice_item_id BIGINT UNSIGNED NOT NULL,
    quantity_returned    DECIMAL(14,3)   NOT NULL,
    refund_amount        DECIMAL(14,2)   NOT NULL,
    reason               VARCHAR(255)    NOT NULL,
    restock              TINYINT(1)      NOT NULL DEFAULT 1,
    returned_at          DATETIME        NOT NULL,
    processed_by_user_id BIGINT UNSIGNED NOT NULL,
    created_at           DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_return_store_number (store_id, return_number),
    UNIQUE KEY uq_return_id_store (id, store_id),
    KEY idx_return_item (sales_invoice_item_id, store_id),
    KEY idx_return_store_date (store_id, returned_at),
    KEY idx_return_processed_by (processed_by_user_id),
    CONSTRAINT fk_return_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- The line must belong to the stated invoice and the same store.
    CONSTRAINT fk_return_item FOREIGN KEY (sales_invoice_item_id, store_id, sales_invoice_id)
        REFERENCES sales_invoice_items (id, store_id, sales_invoice_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_return_processed_by FOREIGN KEY (processed_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_return_quantity CHECK (quantity_returned > 0),
    CONSTRAINT chk_return_refund   CHECK (refund_amount >= 0),
    CONSTRAINT chk_return_reason   CHECK (CHAR_LENGTH(TRIM(reason)) > 0),
    CONSTRAINT chk_return_restock  CHECK (restock IN (0, 1))
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------------
-- stock_movements: append-only ledger of every stock change. Each row changes
-- ONE batch by a signed quantity (+ in, - out). A sale that spans two batches
-- therefore produces two rows. Rows can never be updated or deleted
-- (triggers below); a mistake is corrected with a new compensating row.
-- ---------------------------------------------------------------------------
CREATE TABLE stock_movements (
    id                    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id              BIGINT UNSIGNED NOT NULL,
    product_id            BIGINT UNSIGNED NOT NULL,
    batch_id              BIGINT UNSIGNED NOT NULL,
    movement_type         ENUM('OPENING_STOCK','PURCHASE_RECEIPT','SALE','SALE_CANCELLATION',
                               'SALES_RETURN','ADJUSTMENT_IN','ADJUSTMENT_OUT','DAMAGE','EXPIRED')
                                          NOT NULL,
    quantity_change       DECIMAL(14,3)   NOT NULL,   -- signed
    unit_cost             DECIMAL(12,2)   NOT NULL,   -- cost per unit at the time
    purchase_receipt_id   BIGINT UNSIGNED NULL,
    sales_invoice_item_id BIGINT UNSIGNED NULL,
    sales_return_id       BIGINT UNSIGNED NULL,
    reason                VARCHAR(255)    NULL,
    created_by_user_id    BIGINT UNSIGNED NULL,       -- NULL = system action
    created_at            DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_movement_product_time (store_id, product_id, created_at),
    KEY idx_movement_batch (batch_id),
    KEY idx_movement_receipt (purchase_receipt_id, store_id),
    KEY idx_movement_sale_item (sales_invoice_item_id, store_id),
    KEY idx_movement_return (sales_return_id, store_id),
    KEY idx_movement_user (created_by_user_id),
    CONSTRAINT fk_movement_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    -- The batch must belong to the same store AND the same product.
    CONSTRAINT fk_movement_batch FOREIGN KEY (batch_id, store_id, product_id)
        REFERENCES stock_batches (id, store_id, product_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_movement_receipt FOREIGN KEY (purchase_receipt_id, store_id)
        REFERENCES purchase_receipts (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_movement_sale_item FOREIGN KEY (sales_invoice_item_id, store_id)
        REFERENCES sales_invoice_items (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_movement_return FOREIGN KEY (sales_return_id, store_id)
        REFERENCES sales_returns (id, store_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_movement_user FOREIGN KEY (created_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_movement_cost CHECK (unit_cost >= 0),
    -- Direction must match the type: stock in is positive, stock out is negative.
    CONSTRAINT chk_movement_sign CHECK (
        (movement_type IN ('OPENING_STOCK','PURCHASE_RECEIPT','SALE_CANCELLATION','SALES_RETURN','ADJUSTMENT_IN')
            AND quantity_change > 0)
        OR (movement_type IN ('SALE','ADJUSTMENT_OUT','DAMAGE','EXPIRED') AND quantity_change < 0)
    ),
    -- Each type must carry exactly the reference that explains it.
    CONSTRAINT chk_movement_reference CHECK (
        (movement_type = 'PURCHASE_RECEIPT' AND purchase_receipt_id IS NOT NULL
            AND sales_invoice_item_id IS NULL AND sales_return_id IS NULL)
        OR (movement_type IN ('SALE','SALE_CANCELLATION') AND sales_invoice_item_id IS NOT NULL
            AND purchase_receipt_id IS NULL AND sales_return_id IS NULL)
        OR (movement_type = 'SALES_RETURN' AND sales_return_id IS NOT NULL
            AND purchase_receipt_id IS NULL AND sales_invoice_item_id IS NULL)
        OR (movement_type IN ('OPENING_STOCK','ADJUSTMENT_IN','ADJUSTMENT_OUT','DAMAGE','EXPIRED')
            AND purchase_receipt_id IS NULL AND sales_invoice_item_id IS NULL AND sales_return_id IS NULL)
    ),
    -- No unexplained manual changes: these types need a written reason.
    CONSTRAINT chk_movement_reason CHECK (
        movement_type NOT IN ('ADJUSTMENT_IN','ADJUSTMENT_OUT','DAMAGE','EXPIRED')
        OR (reason IS NOT NULL AND CHAR_LENGTH(TRIM(reason)) > 0)
    )
) ENGINE=InnoDB;

-- Append-only enforcement for the stock ledger.
DELIMITER $$

CREATE TRIGGER trg_stock_movements_no_update
BEFORE UPDATE ON stock_movements
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'stock_movements is append-only: updates are not allowed';
END$$

CREATE TRIGGER trg_stock_movements_no_delete
BEFORE DELETE ON stock_movements
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'stock_movements is append-only: deletes are not allowed';
END$$

DELIMITER ;
