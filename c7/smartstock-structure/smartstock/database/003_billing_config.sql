-- SmartStock 2.0 - Migration 003: billing configuration on stores
-- Requires: 001_init_schema.sql, 002_inventory_transactions.sql, MySQL 8.0.16+
--
-- Adds two columns to stores (the only existing table touched):
--   tax_rate_percent  Tax added on top of the discounted subtotal of every invoice.
--                     0.00 means "tax not configured" (no tax is charged).
--   invoice_sequence  Last invoice number issued by this store. The billing code
--                     increments it inside the invoice transaction, which gives
--                     gap-free, per-store numbers (INV-000001, INV-000002, ...) and
--                     serialises invoice creation per store.

USE smartstock;

ALTER TABLE stores
    ADD COLUMN tax_rate_percent DECIMAL(5,2)     NOT NULL DEFAULT 0.00 AFTER currency_code,
    ADD COLUMN invoice_sequence BIGINT UNSIGNED  NOT NULL DEFAULT 0    AFTER tax_rate_percent,
    ADD CONSTRAINT chk_stores_tax_rate CHECK (tax_rate_percent >= 0 AND tax_rate_percent <= 100);
