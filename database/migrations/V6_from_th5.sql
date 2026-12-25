-- Optional manual migration for a TH5 database before its first TH6 startup.
-- Run once. On a new database, use create_databases.sql and let the services create their tables.
-- Existing unit_cost, stock state and checkout keys remain NULL because TH5 did not record them.

USE product_db;
ALTER TABLE products ADD COLUMN archived BIT(1) NULL;
-- cost_price is already present in the TH5 Product entity. Hibernate adds it if an older DB lacks it.

CREATE TABLE IF NOT EXISTS stock_operations (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    state VARCHAR(12) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS stock_operation_lines (
    operation_id VARCHAR(36) NOT NULL,
    product_id INT NULL,
    stock_delta INT NULL,
    name VARCHAR(255) NULL,
    price DECIMAL(10, 2) NULL,
    cost_price DECIMAL(10, 2) NULL,
    quantity INT NULL,
    CONSTRAINT fk_stock_operation FOREIGN KEY (operation_id) REFERENCES stock_operations (id)
) ENGINE=InnoDB;

USE order_db;
ALTER TABLE orders
    MODIFY total_amount DECIMAL(18, 2) NOT NULL,
    ADD COLUMN checkout_key VARCHAR(36) NULL,
    ADD COLUMN checkout_items TEXT NULL,
    ADD COLUMN legacy_completion BIT(1) NULL,
    ADD CONSTRAINT uk_orders_checkout_key UNIQUE (checkout_key);
ALTER TABLE order_items
    MODIFY unit_price DECIMAL(18, 2) NOT NULL,
    MODIFY total_price DECIMAL(18, 2) NOT NULL,
    ADD COLUMN unit_cost DECIMAL(18, 2) NULL,
    ADD COLUMN stock_after INT NULL,
    ADD COLUMN stock_reserved BIT(1) NULL;

USE report_db;
ALTER TABLE orders_reports
    MODIFY total_revenue DECIMAL(18, 2) NOT NULL,
    MODIFY total_cost DECIMAL(18, 2) NOT NULL,
    MODIFY total_profit DECIMAL(18, 2) NOT NULL,
    ADD COLUMN historical_prices BIT(1) NULL;
ALTER TABLE product_reports
    MODIFY revenue DECIMAL(18, 2) NOT NULL,
    MODIFY cost DECIMAL(18, 2) NOT NULL,
    MODIFY profit DECIMAL(18, 2) NOT NULL,
    ADD COLUMN product_name VARCHAR(255) NULL;
