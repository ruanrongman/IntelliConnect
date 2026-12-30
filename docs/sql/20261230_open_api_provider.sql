-- MySQL 8. Incremental migration for existing open API deployments adding multi-tenant provider authorization.
CREATE TABLE api_application_provider (
    id INT AUTO_INCREMENT PRIMARY KEY,
    application_id INT NOT NULL,
    provider_id INT NOT NULL,
    enabled BIT NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uk_api_app_provider (application_id, provider_id),
    INDEX ix_api_provider_id (provider_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
