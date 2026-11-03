DROP TABLE IF EXISTS sessions;
DROP TABLE IF EXISTS permissions;
DROP TABLE IF EXISTS upload_batch_files;
DROP TABLE IF EXISTS upload_batches;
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

CREATE TABLE upload_batches (
    id UUID PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    finalized_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_upload_batches_owner
        FOREIGN KEY (owner_id)
        REFERENCES users(id)
        ON DELETE CASCADE
);

CREATE TABLE upload_batch_files (
    batch_id UUID NOT NULL,
    file_id BIGINT NOT NULL,

    CONSTRAINT pk_upload_batch_files
        PRIMARY KEY (batch_id, file_id),

    CONSTRAINT fk_upload_batch_files_batch
        FOREIGN KEY (batch_id)
        REFERENCES upload_batches(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_upload_batch_files_file
        FOREIGN KEY (file_id)
        REFERENCES files(id)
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
        WHERE id = p_file_id AND owner_id = p_owner_id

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
          AND NOT child.id = ANY(file_tree.visited_ids)
    )
    SELECT file_tree.relative_path,
           file_tree.storage_key,
           file_tree.mime_type,
           file_tree.is_directory
    FROM file_tree
    ORDER BY file_tree.relative_path;
$$ LANGUAGE SQL STABLE;

CREATE OR REPLACE FUNCTION recalculate_folder_sizes(p_owner_id BIGINT, p_folder_ids BIGINT[])
RETURNS VOID AS $$
DECLARE
    affected_folder RECORD;
BEGIN
    FOR affected_folder IN
        WITH RECURSIVE affected_folders(folder_id) AS (
            SELECT requested.folder_id
            FROM unnest(COALESCE(p_folder_ids, ARRAY[]::BIGINT[])) AS requested(folder_id)
            JOIN files directory
                ON directory.id = requested.folder_id
                AND directory.owner_id = p_owner_id
                AND directory.is_directory = TRUE

            UNION

            SELECT parent.id
            FROM affected_folders affected
            JOIN files current_folder
                ON current_folder.id = affected.folder_id
                AND current_folder.owner_id = p_owner_id
                AND current_folder.is_directory = TRUE
            JOIN files parent
                ON parent.id = current_folder.parent_id
                AND parent.owner_id = p_owner_id
                AND parent.is_directory = TRUE
        )
        SELECT folder_id
        FROM affected_folders
        ORDER BY folder_id
    LOOP
        PERFORM 1
        FROM files
        WHERE id = affected_folder.folder_id
            AND owner_id = p_owner_id
            AND is_directory = TRUE
        FOR UPDATE;
    END LOOP;

    WITH RECURSIVE affected_folders(folder_id) AS (
        SELECT requested.folder_id
        FROM unnest(COALESCE(p_folder_ids, ARRAY[]::BIGINT[])) AS requested(folder_id)
        JOIN files directory
            ON directory.id = requested.folder_id
            AND directory.owner_id = p_owner_id
            AND directory.is_directory = TRUE

        UNION

        SELECT parent.id
        FROM affected_folders affected
        JOIN files current_folder
            ON current_folder.id = affected.folder_id
            AND current_folder.owner_id = p_owner_id
            AND current_folder.is_directory = TRUE
        JOIN files parent
            ON parent.id = current_folder.parent_id
            AND parent.owner_id = p_owner_id
            AND parent.is_directory = TRUE
    ),
    folder_tree(folder_id, descendant_id, descendant_is_directory) AS (
        SELECT affected.folder_id, child.id, child.is_directory
        FROM affected_folders affected
        JOIN files child
            ON child.parent_id = affected.folder_id
            AND child.owner_id = p_owner_id

        UNION ALL

        SELECT tree.folder_id, nested.id, nested.is_directory
        FROM folder_tree tree
        JOIN files nested
            ON nested.parent_id = tree.descendant_id
            AND nested.owner_id = p_owner_id
        WHERE tree.descendant_is_directory = TRUE
    ),
    folder_totals AS (
        SELECT tree.folder_id,
               COALESCE(SUM(descendant.size) FILTER (WHERE tree.descendant_is_directory = FALSE), 0)::BIGINT AS total_size
        FROM folder_tree tree
        JOIN files descendant ON descendant.id = tree.descendant_id
        GROUP BY tree.folder_id
    )
    UPDATE files directory
    SET size = COALESCE(folder_totals.total_size, 0)
    FROM affected_folders affected
    LEFT JOIN folder_totals ON folder_totals.folder_id = affected.folder_id
    WHERE directory.id = affected.folder_id
        AND directory.owner_id = p_owner_id
        AND directory.is_directory = TRUE;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION finalize_upload_batch(p_batch_id UUID, p_owner_id BIGINT)
RETURNS BOOLEAN AS $$
DECLARE
    batch_finalized_at TIMESTAMPTZ;
    affected_folder_ids BIGINT[];
BEGIN
    SELECT finalized_at
    INTO batch_finalized_at
    FROM upload_batches
    WHERE id = p_batch_id AND owner_id = p_owner_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RETURN FALSE;
    END IF;

    IF batch_finalized_at IS NOT NULL THEN
        RETURN TRUE;
    END IF;

    SELECT array_agg(DISTINCT file_entry.parent_id)
    INTO affected_folder_ids
    FROM upload_batch_files batch_file
    JOIN files file_entry ON file_entry.id = batch_file.file_id
    WHERE batch_file.batch_id = p_batch_id
        AND file_entry.owner_id = p_owner_id
        AND file_entry.parent_id IS NOT NULL;

    PERFORM recalculate_folder_sizes(p_owner_id, affected_folder_ids);

    DELETE FROM upload_batch_files
    WHERE batch_id = p_batch_id;

    UPDATE upload_batches
    SET finalized_at = CURRENT_TIMESTAMP
    WHERE id = p_batch_id AND owner_id = p_owner_id;

    RETURN TRUE;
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
