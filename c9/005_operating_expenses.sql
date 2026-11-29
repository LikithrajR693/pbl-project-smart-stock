-- SmartStock 2.0 - Migration 005: operating expenses
-- Requires: 001-004 and MySQL 8.0.16+
--
-- Operating expenses are the running costs of the shop (rent, salaries, electricity ...).
-- They are NOT part of cost of goods sold: gross profit is calculated from sales and the
-- cost of the goods sold, and operating expenses are only deducted afterwards to reach
-- net profit.
--
-- Records are never edited or deleted. A wrong entry is VOIDED (with a reason) and a
-- correct one is entered again, so the history of what was recorded is always kept.
-- Voided entries are ignored in profit calculations.
-- expense_date is the shop's local calendar date (the date the cost belongs to).

USE smartstock;

CREATE TABLE operating_expenses (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    store_id            BIGINT UNSIGNED NOT NULL,
    category            ENUM('RENT','SALARIES','UTILITIES','TRANSPORT','MAINTENANCE',
                             'MARKETING','TAXES_AND_FEES','OTHER') NOT NULL,
    description         VARCHAR(255)    NOT NULL,
    amount              DECIMAL(14,2)   NOT NULL,
    expense_date        DATE            NOT NULL,
    recorded_by_user_id BIGINT UNSIGNED NOT NULL,
    voided_at           DATETIME        NULL,
    voided_by_user_id   BIGINT UNSIGNED NULL,
    void_reason         VARCHAR(255)    NULL,
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_expense_store_date (store_id, expense_date),
    KEY idx_expense_recorded_by (recorded_by_user_id),
    KEY idx_expense_voided_by (voided_by_user_id),
    CONSTRAINT fk_expense_store FOREIGN KEY (store_id) REFERENCES stores (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_expense_recorded_by FOREIGN KEY (recorded_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_expense_voided_by FOREIGN KEY (voided_by_user_id) REFERENCES users (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT chk_expense_amount      CHECK (amount > 0),
    CONSTRAINT chk_expense_description CHECK (CHAR_LENGTH(TRIM(description)) > 0),
    -- A void always carries who, when and why; an active entry carries none of them.
    CONSTRAINT chk_expense_void CHECK (
        (voided_at IS NULL AND voided_by_user_id IS NULL AND void_reason IS NULL)
        OR (voided_at IS NOT NULL AND voided_by_user_id IS NOT NULL
            AND void_reason IS NOT NULL AND CHAR_LENGTH(TRIM(void_reason)) > 0)
    )
) ENGINE=InnoDB;

DELIMITER $$

-- The only allowed change is voiding an active entry. Nothing else may change.
CREATE TRIGGER trg_expense_only_void
BEFORE UPDATE ON operating_expenses
FOR EACH ROW
BEGIN
    IF OLD.voided_at IS NOT NULL THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'operating_expenses: a voided entry cannot be changed';
    END IF;
    IF NOT (NEW.store_id <=> OLD.store_id
            AND NEW.category <=> OLD.category
            AND NEW.description <=> OLD.description
            AND NEW.amount <=> OLD.amount
            AND NEW.expense_date <=> OLD.expense_date
            AND NEW.recorded_by_user_id <=> OLD.recorded_by_user_id
            AND NEW.created_at <=> OLD.created_at) THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'operating_expenses: entries cannot be edited, void and re-enter instead';
    END IF;
END$$

CREATE TRIGGER trg_expense_no_delete
BEFORE DELETE ON operating_expenses
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'operating_expenses: entries cannot be deleted, void them instead';
END$$

DELIMITER ;
