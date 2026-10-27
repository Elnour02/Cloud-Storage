DROP TABLE IF EXISTS sessions;
DROP TABLE IF EXISTS permissions;
DROP TABLE IF EXISTS files;
DROP TABLE IF EXISTS users;

----------------------------------------------------------------------------------------------------------------
-- TABLES
----------------------------------------------------------------------------------------------------------------

CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    storage_used BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE files (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    parent_id BIGINT,
    owner_id BIGINT NOT NULL,
    storage_key TEXT,
    size BIGINT NOT NULL DEFAULT 0,
    mime_type VARCHAR(255),
    is_directory BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    modified_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_files_parent
        FOREIGN KEY (parent_id)
        REFERENCES files(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_files_owner
        FOREIGN KEY (owner_id)
        REFERENCES users(id)
        ON DELETE CASCADE,

    CONSTRAINT check_file_size
        CHECK (size >= 0),

    CONSTRAINT check_root_is_directory
        CHECK (parent_id IS NOT NULL OR is_directory = TRUE)
);

CREATE TABLE permissions (
    id BIGSERIAL PRIMARY KEY,
    file_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    permission VARCHAR(50) NOT NULL,

    CONSTRAINT fk_permissions_file
        FOREIGN KEY (file_id)
        REFERENCES files(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_permissions_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE,

    CONSTRAINT unique_file_user_permission
        UNIQUE (file_id, user_id)
);

CREATE TABLE sessions (
    session_id_hash VARCHAR(255) PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_sessions_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE
);

----------------------------------------------------------------------------------------------------------------
-- TRIGGERS
----------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION create_user_root_folder()
RETURNS TRIGGER AS $$
BEGIN
    INSERT INTO files (name, parent_id, owner_id, is_directory)
    VALUES (NEW.username, NULL, NEW.id, TRUE);

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_create_user_root_folder
AFTER INSERT ON users
FOR EACH ROW
EXECUTE FUNCTION create_user_root_folder();

----------------------------------------------------------------------------------------------------------------
-- INDEXES
----------------------------------------------------------------------------------------------------------------

CREATE INDEX idx_sessions_expires_at ON sessions (expires_at);

CREATE UNIQUE INDEX unique_root_directory_per_owner ON files (owner_id)
    WHERE parent_id IS NULL AND is_directory = TRUE;

CREATE INDEX idx_files_parent_owner_listing ON files (parent_id, owner_id, is_directory DESC, name);

CREATE UNIQUE INDEX unique_directory_name_per_parent
    ON files (parent_id, name)
    WHERE parent_id IS NOT NULL AND is_directory = TRUE;

CREATE UNIQUE INDEX unique_file_name_per_parent
    ON files (parent_id, name)
    WHERE parent_id IS NOT NULL AND is_directory = FALSE;
