CREATE TABLE IF NOT EXISTS account (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(32) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS offer (
    id VARCHAR(36) PRIMARY KEY,
    title VARCHAR(80) NOT NULL,
    initial_stock INT NOT NULL,
    remaining INT NOT NULL,
    starts_at BIGINT NOT NULL,
    ends_at BIGINT NOT NULL,
    CHECK (remaining >= 0 AND remaining <= initial_stock)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS coupon_order (
    id CHAR(36) PRIMARY KEY,
    offer_id VARCHAR(36) NOT NULL,
    user_id BIGINT NOT NULL,
    status VARCHAR(12) NOT NULL,
    created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY one_per_user (offer_id, user_id),
    FOREIGN KEY (offer_id) REFERENCES offer(id),
    FOREIGN KEY (user_id) REFERENCES account(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS shop (
    id BIGINT PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    address VARCHAR(160) NOT NULL
) ENGINE=InnoDB;

INSERT IGNORE INTO shop(id,name,address) VALUES
  (1,'Maple Coffee','18 Maple Road'),
  (2,'Lake Bakery','11 Lake Street'),
  (3,'Cedar Books','7 Cedar Lane');
