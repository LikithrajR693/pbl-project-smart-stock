-- SmartStock 2.0 - Migration 007: notifications (Prompt 21)
-- Follows migration 006 (market prices); requires stores, users, and products.
-- Requires MySQL 8.0.16+.
-- The AI service decides which alerts are true; this table stores them.
-- Duplicate prevention: at most ONE active (OPEN or ACKNOWLEDGED) notification
-- per store and dedupe_key. Resolved rows are kept as history, so the same
-- condition can raise a fresh alert after it has cleared and then returned.

USE smartstock;

CREATE TABLE notifications (
    id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id           BIGINT UNSIGNED NOT NULL,
    product_id         BIGINT UNSIGNED NULL,
    alert_type         VARCHAR(30)  NOT NULL,
    severity           VARCHAR(10)  NOT NULL,
    status             VARCHAR(15)  NOT NULL DEFAULT 'OPEN',
    title              VARCHAR(200) NOT NULL,
    message            TEXT         NOT NULL,
    details            JSON         NULL,
    dedupe_key         VARCHAR(190) NOT NULL,
    -- equals dedupe_key while the alert is active, NULL once resolved;
    -- MySQL allows many NULLs in a unique index, so history is unrestricted
    active_dedupe_key  VARCHAR(190) GENERATED ALWAYS AS
                         (IF(status IN ('OPEN', 'ACKNOWLEDGED'), dedupe_key, NULL)) STORED,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    acknowledged_at    TIMESTAMP    NULL,
    acknowledged_by    BIGINT UNSIGNED NULL,
    resolved_at        TIMESTAMP    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_notifications_active (store_id, active_dedupe_key),
    KEY idx_notifications_store_status (store_id, status, created_at),
    KEY idx_notifications_product (product_id),
    CONSTRAINT fk_notifications_store   FOREIGN KEY (store_id)        REFERENCES stores (id),
    CONSTRAINT fk_notifications_product FOREIGN KEY (product_id)      REFERENCES products (id),
    CONSTRAINT fk_notifications_user    FOREIGN KEY (acknowledged_by) REFERENCES users (id),
    CONSTRAINT chk_notifications_type CHECK (alert_type IN
        ('CRITICAL_STOCK', 'STOCKOUT_WARNING', 'LOW_STOCK', 'PRICE_TREND', 'SEASONAL_DEMAND')),
    CONSTRAINT chk_notifications_severity CHECK (severity IN ('CRITICAL', 'WARNING', 'INFO')),
    CONSTRAINT chk_notifications_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    CONSTRAINT chk_notifications_key CHECK (CHAR_LENGTH(dedupe_key) > 0),
    CONSTRAINT chk_notifications_resolved CHECK (status <> 'RESOLVED' OR resolved_at IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- A notification's product must belong to the same store (store isolation).
DELIMITER //
CREATE TRIGGER trg_notifications_store_check BEFORE INSERT ON notifications
FOR EACH ROW
BEGIN
    IF NEW.product_id IS NOT NULL
       AND (SELECT p.store_id FROM products p WHERE p.id = NEW.product_id) <> NEW.store_id THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'notification product belongs to a different store';
    END IF;
END//
CREATE TRIGGER trg_notifications_store_update_check BEFORE UPDATE ON notifications
FOR EACH ROW
BEGIN
    IF NEW.product_id IS NOT NULL
       AND (SELECT p.store_id FROM products p WHERE p.id = NEW.product_id) <> NEW.store_id THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'notification product belongs to a different store';
    END IF;
END//
DELIMITER ;
