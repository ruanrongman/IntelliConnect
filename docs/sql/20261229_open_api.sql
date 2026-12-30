-- MySQL 8. Run once before starting the updated backend on an existing database.
-- Resolve any duplicate device_id rows before applying the unique index.
SELECT device_id, COUNT(*) AS bindings FROM ota_xiaozhi
GROUP BY device_id HAVING COUNT(*) > 1;

ALTER TABLE ota_xiaozhi
    ADD COLUMN client_digest VARCHAR(64) NULL,
    ADD UNIQUE KEY uk_ota_xiaozhi_device (device_id);

CREATE TABLE api_application (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    enabled BIT NOT NULL,
    product_limit INT NOT NULL,
    device_limit INT NOT NULL,
    daily_limit INT NOT NULL,
    owner_user_id INT NULL,
    INDEX ix_api_app_owner (owner_user_id, id),
    created_by VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE api_key (
    id INT AUTO_INCREMENT PRIMARY KEY,
    application_id INT NOT NULL,
    name VARCHAR(255) NOT NULL,
    prefix VARCHAR(255) NOT NULL,
    digest VARCHAR(64) NOT NULL UNIQUE,
    scopes VARCHAR(1024) NOT NULL,
    requests_per_minute INT NOT NULL,
    enabled BIT NOT NULL,
    revoked BIT NOT NULL,
    expires_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX ix_api_key_app (application_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE api_application_product_bind (
    id INT AUTO_INCREMENT PRIMARY KEY,
    application_id INT NOT NULL,
    product_id INT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_api_product (application_id, product_id),
    INDEX ix_api_product_id (product_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE api_application_provider (
    id INT AUTO_INCREMENT PRIMARY KEY,
    application_id INT NOT NULL,
    provider_id INT NOT NULL,
    enabled BIT NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_api_app_provider (application_id, provider_id),
    INDEX ix_api_provider_id (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE api_activation (
    id INT AUTO_INCREMENT PRIMARY KEY,
    device_id VARCHAR(255) NOT NULL,
    digest VARCHAR(64) NOT NULL UNIQUE,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) NULL,
    created_by VARCHAR(255) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE api_access_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    application_id INT NOT NULL,
    key_id INT NOT NULL,
    method VARCHAR(255) NOT NULL,
    route VARCHAR(255) NOT NULL,
    status INT NOT NULL,
    duration_ms BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX ix_api_log_app (application_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
