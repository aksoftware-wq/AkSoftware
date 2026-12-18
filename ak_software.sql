CREATE DATABASE IF NOT EXISTS ak_software;
USE ak_software;

CREATE TABLE IF NOT EXISTS parties (
    party_id INT AUTO_INCREMENT PRIMARY KEY,
    party_name VARCHAR(100) NOT NULL,
    party_type ENUM('CUSTOMER', 'SUPPLIER') NOT NULL,
    phone VARCHAR(15),
    address VARCHAR(255) DEFAULT '',
    gst_no VARCHAR(30) DEFAULT '',
    opening_balance DECIMAL(12, 2) DEFAULT 0.00
);

CREATE TABLE IF NOT EXISTS stock (
    item_id INT AUTO_INCREMENT PRIMARY KEY,
    item_name VARCHAR(50) UNIQUE NOT NULL,
    available_weight_kg DECIMAL(10, 2) DEFAULT 0.00,
    avg_purchase_rate DECIMAL(10, 2) DEFAULT 0.00
);

INSERT IGNORE INTO stock (item_name, available_weight_kg, avg_purchase_rate) VALUES 
('Broiler Birds', 0.00, 0.00),
('Layer Birds', 0.00, 0.00);

CREATE TABLE IF NOT EXISTS transactions (
    txn_id INT AUTO_INCREMENT PRIMARY KEY,
    bill_no VARCHAR(20) NOT NULL,
    txn_date DATE NOT NULL,
    txn_type ENUM('PURCHASE', 'SALE') NOT NULL,
    party_id INT,
    company_name VARCHAR(100) DEFAULT '',
    remarks VARCHAR(200) DEFAULT '',
    vehicle_no VARCHAR(50) DEFAULT '',
    item_name VARCHAR(50),
    birds_count INT DEFAULT 0,
    net_weight_kg DECIMAL(10, 2) NOT NULL,
    rate_per_kg DECIMAL(10, 2) NOT NULL,
    tcs_amount DECIMAL(10, 2) DEFAULT 0.00,
    total_amount DECIMAL(10, 2) NOT NULL,
    paid_amount DECIMAL(10, 2) NOT NULL,
    balance_due DECIMAL(10, 2) NOT NULL,
    FOREIGN KEY (party_id) REFERENCES parties(party_id)
);

CREATE TABLE IF NOT EXISTS expenses (
    expense_id INT AUTO_INCREMENT PRIMARY KEY,
    expense_date DATE NOT NULL,
    category VARCHAR(100) NOT NULL,
    amount DECIMAL(10, 2) NOT NULL,
    notes VARCHAR(255)
);

CREATE TABLE IF NOT EXISTS mortality_logs (
    log_id INT AUTO_INCREMENT PRIMARY KEY,
    log_date DATE NOT NULL,
    item_name VARCHAR(50) NOT NULL,
    loss_weight_kg DECIMAL(10, 2) NOT NULL,
    reason VARCHAR(150)
);

CREATE TABLE IF NOT EXISTS party_payments (
    payment_id INT AUTO_INCREMENT PRIMARY KEY,
    payment_date DATE NOT NULL,
    party_id INT NOT NULL,
    payment_mode VARCHAR(30) NOT NULL,
    amount DECIMAL(10, 2) NOT NULL,
    remarks VARCHAR(150),
    FOREIGN KEY (party_id) REFERENCES parties(party_id)
);

INSERT IGNORE INTO parties (party_id, party_name, party_type, phone, address, gst_no, opening_balance) VALUES 
(1, 'Venky Poultry Farm', 'SUPPLIER', '9876543210', '', '', 0.00),
(2, 'Pramodh Broiler Traders', 'CUSTOMER', '9123456780', '', '', 0.00);
