-- Only for installations that already have api_application without owner_user_id.
-- Legacy and hardware applications stay separate from personal accounts.
ALTER TABLE api_application
    ADD COLUMN owner_user_id INT NULL,
    ADD INDEX ix_api_app_owner (owner_user_id, id);
