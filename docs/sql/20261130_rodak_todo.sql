CREATE TABLE IF NOT EXISTS rodak_inbox_todo (
  task_id INT NOT NULL PRIMARY KEY,
  device_id BIGINT NOT NULL,
  binding_version BIGINT NOT NULL,
  notice_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  due_at BIGINT NOT NULL,
  next_cron_at BIGINT NULL,
  snoozed_until BIGINT NULL,
  done BOOLEAN NOT NULL DEFAULT FALSE,
  UNIQUE KEY uk_rodak_todo_notice (device_id, binding_version, notice_id)
) ENGINE=InnoDB;
