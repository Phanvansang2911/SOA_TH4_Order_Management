-- Run after Product Service first creates its schema, in the database used for the demo.
USE product_db;
SET NAMES utf8mb4;

INSERT INTO products (name, description, price, cost_price, quantity, archived, created_at, updated_at)
SELECT 'Bàn phím · TH6', 'Bàn phím cơ nhỏ gọn, phù hợp góc làm việc.', 150000, 100000, 100, FALSE, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM products WHERE name = 'Bàn phím · TH6');

INSERT INTO products (name, description, price, cost_price, quantity, archived, created_at, updated_at)
SELECT 'Chuột không dây · TH6', 'Chuột không dây có đầu thu USB.', 200000, 90000, 100, FALSE, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM products WHERE name = 'Chuột không dây · TH6');

INSERT INTO products (name, description, price, cost_price, quantity, archived, created_at, updated_at)
SELECT 'Cáp USB-C · TH6', 'Cáp sạc và truyền dữ liệu dài 1 m.', 50000, 30000, 40, FALSE, NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM products WHERE name = 'Cáp USB-C · TH6');
