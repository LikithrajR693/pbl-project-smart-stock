# ER diagram (extracted from `CREATE TABLE` statements)

Only SQL files are parsed. Tables defined solely through JPA/Hibernate entities will not appear.

```mermaid
erDiagram
  users {
    BIGINT id PK
    VARCHAR email
    VARCHAR password_hash
    VARCHAR full_name
    VARCHAR phone
    TINYINT is_active
    DATETIME last_login_at
    DATETIME created_at
    DATETIME updated_at
  }
  stores {
    BIGINT id PK
    VARCHAR name
    VARCHAR address_line
    VARCHAR city
    VARCHAR district
    VARCHAR state
    VARCHAR postal_code
    VARCHAR country
    DECIMAL latitude
    DECIMAL longitude
    VARCHAR timezone
    CHAR currency_code
    TINYINT is_active
    DATETIME created_at
    DATETIME updated_at
  }
  store_users {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT user_id FK
    ENUM role
    TINYINT is_active
    DATETIME created_at
    DATETIME updated_at
  }
  product_categories {
    BIGINT id PK
    BIGINT store_id FK
    VARCHAR name
    VARCHAR description
    TINYINT is_active
    DATETIME created_at
    DATETIME updated_at
  }
  suppliers {
    BIGINT id PK
    BIGINT store_id FK
    VARCHAR name
    VARCHAR contact_person
    VARCHAR phone
    VARCHAR email
    VARCHAR address
    SMALLINT default_lead_time_days
    VARCHAR notes
    TINYINT is_active
    DATETIME created_at
    DATETIME updated_at
  }
  products {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT category_id
    BIGINT supplier_id
    VARCHAR name
    VARCHAR sku
    VARCHAR unit
    DECIMAL purchase_price
    DECIMAL selling_price
    DECIMAL min_stock_level
    SMALLINT lead_time_days
    TINYINT is_active
    DATETIME created_at
    DATETIME updated_at
  }
  purchase_orders {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT supplier_id
    VARCHAR po_number
    ENUM status
    DATE order_date
    DATE expected_delivery_date
    DECIMAL subtotal_amount
    DECIMAL tax_amount
    DECIMAL total_amount
    VARCHAR notes
    BIGINT created_by_user_id FK
    DATETIME created_at
    DATETIME updated_at
  }
  purchase_order_items {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT purchase_order_id
    BIGINT product_id
    DECIMAL quantity_ordered
    DECIMAL unit_price
    DECIMAL line_total
    DATETIME created_at
  }
  purchase_receipts {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT supplier_id
    BIGINT purchase_order_id
    VARCHAR receipt_number
    VARCHAR supplier_invoice_number
    DATETIME received_at
    VARCHAR notes
    BIGINT received_by_user_id FK
    DATETIME created_at
  }
  stock_batches {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT product_id
    ENUM source
    BIGINT purchase_receipt_id
    BIGINT purchase_order_item_id
    VARCHAR batch_code
    DECIMAL unit_cost
    DECIMAL initial_quantity
    DECIMAL remaining_quantity
    DATETIME received_at
    DATE manufactured_date
    DATE expiry_date
    DATETIME created_at
    DATETIME updated_at
  }
  sales_invoices {
    BIGINT id PK
    BIGINT store_id FK
    VARCHAR invoice_number
    VARCHAR idempotency_key
    ENUM status
    DATETIME invoice_date
    VARCHAR customer_name
    VARCHAR customer_phone
    DECIMAL subtotal_amount
    DECIMAL discount_amount
    DECIMAL tax_amount
    DECIMAL total_amount
    ENUM payment_method
    BIGINT created_by_user_id FK
    DATETIME cancelled_at
    VARCHAR cancel_reason
    DATETIME created_at
    DATETIME updated_at
  }
  sales_invoice_items {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT sales_invoice_id
    BIGINT product_id
    VARCHAR product_name
    VARCHAR sku
    DECIMAL quantity
    DECIMAL unit_price
    DECIMAL discount_amount
    DECIMAL line_total
    DECIMAL cost_of_goods_sold
    DATETIME created_at
  }
  sales_returns {
    BIGINT id PK
    BIGINT store_id FK
    VARCHAR return_number
    BIGINT sales_invoice_id
    BIGINT sales_invoice_item_id
    DECIMAL quantity_returned
    DECIMAL refund_amount
    VARCHAR reason
    TINYINT restock
    DATETIME returned_at
    BIGINT processed_by_user_id FK
    DATETIME created_at
  }
  stock_movements {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT product_id
    BIGINT batch_id
    ENUM movement_type
    DECIMAL quantity_change
    DECIMAL unit_cost
    BIGINT purchase_receipt_id
    BIGINT sales_invoice_item_id
    BIGINT sales_return_id
    VARCHAR reason
    BIGINT created_by_user_id FK
    DATETIME created_at
  }
  supplier_prices {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT supplier_id
    BIGINT product_id
    DECIMAL unit_price
    DATE effective_date
    VARCHAR note
    BIGINT recorded_by_user_id FK
    DATETIME created_at
  }
  operating_expenses {
    BIGINT id PK
    BIGINT store_id FK
    ENUM category
    VARCHAR description
    DECIMAL amount
    DATE expense_date
    BIGINT recorded_by_user_id FK
    DATETIME voided_at
    BIGINT voided_by_user_id FK
    VARCHAR void_reason
    DATETIME created_at
  }
  market_price_imports {
    BIGINT id PK
    BIGINT store_id FK
    ENUM source
    ENUM status
    DATETIME started_at
    DATETIME finished_at
    VARCHAR file_name
    VARCHAR resource_id
    INT rows_read
    INT rows_inserted
    INT rows_duplicate
    INT rows_rejected
    VARCHAR error_summary
    BIGINT triggered_by_user_id FK
  }
  market_prices {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT scope_store_id
    VARCHAR commodity
    VARCHAR variety
    VARCHAR grade
    VARCHAR state
    VARCHAR district
    VARCHAR market
    DATE observation_date
    DECIMAL min_price
    DECIMAL max_price
    DECIMAL modal_price
    ENUM unit
    CHAR currency
    ENUM source
    VARCHAR source_detail
    BIGINT import_id FK
    DATETIME retrieved_at
  }
  notifications {
    BIGINT id PK
    BIGINT store_id FK
    BIGINT product_id FK
    VARCHAR alert_type
    VARCHAR severity
    VARCHAR status
    VARCHAR title
    TEXT message
    JSON details
    VARCHAR dedupe_key
    VARCHAR active_dedupe_key
    TIMESTAMP created_at
    TIMESTAMP acknowledged_at
    BIGINT acknowledged_by FK
    TIMESTAMP resolved_at
  }
  stores ||--o{ store_users : "store_id"
  users ||--o{ store_users : "user_id"
  stores ||--o{ product_categories : "store_id"
  stores ||--o{ suppliers : "store_id"
  stores ||--o{ products : "store_id"
  product_categories ||--o{ products : "category_id, store_id"
  suppliers ||--o{ products : "supplier_id, store_id"
  stores ||--o{ purchase_orders : "store_id"
  suppliers ||--o{ purchase_orders : "supplier_id, store_id"
  users ||--o{ purchase_orders : "created_by_user_id"
  stores ||--o{ purchase_order_items : "store_id"
  purchase_orders ||--o{ purchase_order_items : "purchase_order_id, store_id"
  products ||--o{ purchase_order_items : "product_id, store_id"
  stores ||--o{ purchase_receipts : "store_id"
  suppliers ||--o{ purchase_receipts : "supplier_id, store_id"
  purchase_orders ||--o{ purchase_receipts : "purchase_order_id, store_id, supplier_id"
  users ||--o{ purchase_receipts : "received_by_user_id"
  stores ||--o{ stock_batches : "store_id"
  products ||--o{ stock_batches : "product_id, store_id"
  purchase_receipts ||--o{ stock_batches : "purchase_receipt_id, store_id"
  purchase_order_items ||--o{ stock_batches : "purchase_order_item_id, store_id, product_id"
  stores ||--o{ sales_invoices : "store_id"
  users ||--o{ sales_invoices : "created_by_user_id"
  stores ||--o{ sales_invoice_items : "store_id"
  sales_invoices ||--o{ sales_invoice_items : "sales_invoice_id, store_id"
  products ||--o{ sales_invoice_items : "product_id, store_id"
  stores ||--o{ sales_returns : "store_id"
  sales_invoice_items ||--o{ sales_returns : "sales_invoice_item_id, store_id, sales_invoice_id"
  users ||--o{ sales_returns : "processed_by_user_id"
  stores ||--o{ stock_movements : "store_id"
  stock_batches ||--o{ stock_movements : "batch_id, store_id, product_id"
  purchase_receipts ||--o{ stock_movements : "purchase_receipt_id, store_id"
  sales_invoice_items ||--o{ stock_movements : "sales_invoice_item_id, store_id"
  sales_returns ||--o{ stock_movements : "sales_return_id, store_id"
  users ||--o{ stock_movements : "created_by_user_id"
  stores ||--o{ supplier_prices : "store_id"
  suppliers ||--o{ supplier_prices : "supplier_id, store_id"
  products ||--o{ supplier_prices : "product_id, store_id"
  users ||--o{ supplier_prices : "recorded_by_user_id"
  stores ||--o{ stores : "store_id"
  stores ||--o{ operating_expenses : "store_id"
  users ||--o{ operating_expenses : "recorded_by_user_id"
  users ||--o{ operating_expenses : "voided_by_user_id"
  stores ||--o{ market_price_imports : "store_id"
  users ||--o{ market_price_imports : "triggered_by_user_id"
  stores ||--o{ market_prices : "store_id"
  market_price_imports ||--o{ market_prices : "import_id"
  stores ||--o{ notifications : "store_id"
  products ||--o{ notifications : "product_id"
  users ||--o{ notifications : "acknowledged_by"
```

Tables: 19; foreign keys: 50. SQL files read: database/001_init_schema.sql, database/002_inventory_transactions.sql, database/003_billing_config.sql, database/004_suppliers_purchasing.sql, database/005_operating_expenses.sql, database/006_market_prices.sql, database/007_notifications.sql
