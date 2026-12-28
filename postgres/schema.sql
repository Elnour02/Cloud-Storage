----------------------------------------------------------------------------------------------------------------
-- ENUMS
----------------------------------------------------------------------------------------------------------------

CREATE TYPE file_permission AS ENUM ('read', 'write');

----------------------------------------------------------------------------------------------------------------
-- TABLES
----------------------------------------------------------------------------------------------------------------

CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(20) NOT NULL UNIQUE,
    password_hash VARCHAR(96) NOT NULL,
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
    trashed_at TIMESTAMPTZ,
    trash_root_id BIGINT,

    CONSTRAINT fk_files_parent
        FOREIGN KEY (parent_id)
        REFERENCES files(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_files_owner
        FOREIGN KEY (owner_id)
        REFERENCES users(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_files_trash_root
        FOREIGN KEY (trash_root_id)
        REFERENCES files(id)
        ON DELETE CASCADE,

    CONSTRAINT check_file_size
        CHECK (size >= 0),

    CONSTRAINT check_root_is_directory
        CHECK (parent_id IS NOT NULL OR is_directory = TRUE),

    CONSTRAINT check_trash_columns
        CHECK ((trashed_at IS NULL) = (trash_root_id IS NULL)),

    CONSTRAINT check_root_not_trashed
        CHECK (parent_id IS NOT NULL OR trashed_at IS NULL)
);

CREATE TABLE permissions (
    id BIGSERIAL PRIMARY KEY,
    file_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    permission file_permission NOT NULL,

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
    session_id_hash VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT fk_sessions_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE
);

----------------------------------------------------------------------------------------------------------------
-- FUNCTIONS
----------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION get_download_tree(p_file_id BIGINT, p_owner_id BIGINT)
RETURNS TABLE (
    relative_path TEXT,
    storage_key TEXT,
    mime_type VARCHAR(255),
    is_directory BOOLEAN
) AS $$
    WITH RECURSIVE file_tree AS (
        SELECT id,
               name::TEXT AS relative_path,
               storage_key,
               mime_type,
               is_directory,
               ARRAY[id] AS visited_ids
        FROM files
        WHERE id = p_file_id AND owner_id = p_owner_id AND trashed_at IS NULL

        UNION ALL

        SELECT child.id,
               file_tree.relative_path || '/' || child.name,
               child.storage_key,
               child.mime_type,
               child.is_directory,
               file_tree.visited_ids || child.id
        FROM files child
        JOIN file_tree ON child.parent_id = file_tree.id AND child.owner_id = p_owner_id
        WHERE file_tree.is_directory = TRUE
          AND child.trashed_at IS NULL
          AND NOT child.id = ANY(file_tree.visited_ids)
    )
    SELECT file_tree.relative_path,
           file_tree.storage_key,
           file_tree.mime_type,
           file_tree.is_directory
    FROM file_tree
    ORDER BY file_tree.relative_path;
$$ LANGUAGE SQL STABLE;

CREATE OR REPLACE FUNCTION update_ancestor_folder_sizes(p_owner_id BIGINT, p_folder_id BIGINT, p_size BIGINT)
RETURNS VOID AS $$
DECLARE
    ancestor_folder RECORD;
    folder_count INTEGER := 0;
BEGIN
    -- p_size is negative when an item is moved to the trash; check_file_size stops a size going below zero
    FOR ancestor_folder IN
        WITH RECURSIVE folder_ancestors(id, parent_id) AS (
            SELECT id, parent_id
            FROM files
            WHERE id = p_folder_id
                AND owner_id = p_owner_id
                AND is_directory = TRUE

            UNION

            SELECT parent.id, parent.parent_id
            FROM files parent
            JOIN folder_ancestors child ON parent.id = child.parent_id
            WHERE parent.owner_id = p_owner_id
                AND parent.is_directory = TRUE
        )
        SELECT id
        FROM folder_ancestors
        ORDER BY id
    LOOP
        UPDATE files
        SET size = size + p_size,
            modified_at = CURRENT_TIMESTAMP
        WHERE id = ancestor_folder.id
            AND owner_id = p_owner_id
            AND is_directory = TRUE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Unable to update an ancestor folder size';
        END IF;

        folder_count := folder_count + 1;
    END LOOP;

    IF folder_count = 0 THEN
        RAISE EXCEPTION 'Uploaded file parent folder not found';
    END IF;
END;
$$ LANGUAGE plpgsql;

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

CREATE OR REPLACE FUNCTION update_ancestor_folder_modified_at()
RETURNS TRIGGER AS $$
BEGIN
    IF NEW.parent_id IS NULL THEN
        RETURN NEW;
    END IF;

    WITH RECURSIVE folder_ancestors(id, parent_id) AS (
        SELECT id, parent_id
        FROM files
        WHERE id = NEW.parent_id
            AND owner_id = NEW.owner_id
            AND is_directory = TRUE

        UNION ALL

        SELECT parent.id, parent.parent_id
        FROM files parent
        JOIN folder_ancestors child ON parent.id = child.parent_id
        WHERE parent.owner_id = NEW.owner_id
            AND parent.is_directory = TRUE
    )
    UPDATE files
    SET modified_at = CURRENT_TIMESTAMP
    WHERE id IN (
        SELECT id
        FROM folder_ancestors
    )
        AND owner_id = NEW.owner_id
        AND is_directory = TRUE;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_update_ancestor_folder_modified_at
AFTER UPDATE OF name ON files
FOR EACH ROW
WHEN (OLD.name IS DISTINCT FROM NEW.name)
EXECUTE FUNCTION update_ancestor_folder_modified_at();

----------------------------------------------------------------------------------------------------------------
-- INDEXES
----------------------------------------------------------------------------------------------------------------

CREATE INDEX idx_sessions_expires_at ON sessions (expires_at);

CREATE UNIQUE INDEX unique_root_directory_per_owner ON files (owner_id)
    WHERE parent_id IS NULL AND is_directory = TRUE;

CREATE INDEX idx_files_parent_owner_listing ON files (parent_id, owner_id, is_directory DESC, name);

-- Trashed items do not hold on to their names, so a new item can reuse the name of a trashed one
CREATE UNIQUE INDEX unique_directory_name_per_parent
    ON files (parent_id, name)
    WHERE parent_id IS NOT NULL AND is_directory = TRUE AND trashed_at IS NULL;

CREATE UNIQUE INDEX unique_file_name_per_parent
    ON files (parent_id, name)
    WHERE parent_id IS NOT NULL AND is_directory = FALSE AND trashed_at IS NULL;

-- The trash listing and the daily purge look up only the items users deleted themselves
CREATE INDEX idx_files_trash_roots ON files (owner_id, trashed_at)
    WHERE trash_root_id = id;

CREATE INDEX idx_files_trash_root_id ON files (trash_root_id)
    WHERE trash_root_id IS NOT NULL;
