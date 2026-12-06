CREATE TABLE IF NOT EXISTS rodak_inbox_state (
  device_id BIGINT NOT NULL,
  binding_version BIGINT NOT NULL,
  revision INT UNSIGNED NOT NULL,
  unread_count INT UNSIGNED NOT NULL,
  PRIMARY KEY (device_id, binding_version)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS rodak_inbox_notice (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  device_id BIGINT NOT NULL,
  binding_version BIGINT NOT NULL,
  notice_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  title VARCHAR(160) NOT NULL,
  summary VARCHAR(240) NOT NULL,
  body TEXT NOT NULL,
  created_at BIGINT NOT NULL,
  unread BOOLEAN NOT NULL,
  revision INT UNSIGNED NOT NULL,
  UNIQUE KEY uk_rodak_inbox_notice (device_id, binding_version, notice_id),
  KEY idx_rodak_inbox_newest (device_id, binding_version, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS rodak_inbox_operation (
  device_id BIGINT NOT NULL,
  binding_version BIGINT NOT NULL,
  op_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_json TEXT NOT NULL,
  result_json TEXT NOT NULL,
  PRIMARY KEY (device_id, binding_version, op_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
