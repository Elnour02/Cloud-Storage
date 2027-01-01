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

-- The folders above p_folder_id, from the root down to its parent. No rows when the folder does not exist, is not a
-- directory, is trashed, belongs to another user or is itself the root (which has no parent)
CREATE OR REPLACE FUNCTION get_parent_folder_path(p_folder_id BIGINT, p_owner_id BIGINT)
RETURNS TABLE (
    id BIGINT,
    name VARCHAR(255),
    parent_id BIGINT
) AS $$
    WITH RECURSIVE ancestors(id, name, parent_id, depth, visited_ids) AS (
        SELECT parent.id, parent.name, parent.parent_id, 0, ARRAY[target.id, parent.id]
        FROM files target
        JOIN files parent ON parent.id = target.parent_id AND parent.owner_id = p_owner_id
        WHERE target.id = p_folder_id
            AND target.owner_id = p_owner_id
            AND target.is_directory = TRUE
            AND target.trashed_at IS NULL

        UNION ALL

        SELECT parent.id, parent.name, parent.parent_id, ancestors.depth + 1, ancestors.visited_ids || parent.id
        FROM files parent
        JOIN ancestors ON parent.id = ancestors.parent_id
        WHERE parent.owner_id = p_owner_id
            AND NOT parent.id = ANY(ancestors.visited_ids)
    )
    SELECT ancestors.id, ancestors.name, ancestors.parent_id
    FROM ancestors
    ORDER BY ancestors.depth DESC;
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

-- The extension of a file name, dot included: the part from its last dot, when that dot is neither the first nor the
-- last character. Folders, and names like "notes", ".env" or "draft.", have none
CREATE OR REPLACE FUNCTION file_extension(p_name TEXT, p_is_directory BOOLEAN)
RETURNS TEXT AS $$
    SELECT CASE
        WHEN NOT p_is_directory
            AND position('.' in reverse(p_name)) > 1
            AND position('.' in reverse(p_name)) < char_length(p_name)
            THEN right(p_name, position('.' in reverse(p_name)))
        ELSE ''
    END;
$$ LANGUAGE SQL IMMUTABLE;

-- "name" for 0, then "name (1)", "name (2)", ...; a file keeps its extension after the number, and the part before
-- it is shortened so the result still fits the 255-character name limit
CREATE OR REPLACE FUNCTION numbered_name(p_name TEXT, p_is_directory BOOLEAN, p_number INTEGER)
RETURNS TEXT AS $$
    SELECT CASE
        WHEN p_number = 0 THEN p_name
        ELSE left(left(p_name, char_length(p_name) - char_length(parts.extension)),
                  greatest(0, 255 - char_length(parts.suffix) - char_length(parts.extension)))
             || parts.suffix
             || parts.extension
    END
    FROM (SELECT file_extension(p_name, p_is_directory) AS extension, ' (' || p_number || ')' AS suffix) parts;
$$ LANGUAGE SQL IMMUTABLE;

-- The functions below change the shape of a user's tree. Each takes the user's tree lock first, so for example an
-- upload cannot add a file to a folder while it is being trashed. The lock is released when the transaction ends

-- Creates a folder in folder p_folder_id and moves the modified date of every folder above it forward. Returns FALSE
-- when the parent folder does not exist, is trashed or belongs to another user. A folder of the same name raises
-- unique_violation through unique_directory_name_per_parent; a file of the same name is allowed
CREATE OR REPLACE FUNCTION create_folder(p_owner_id BIGINT, p_folder_id BIGINT, p_name TEXT)
RETURNS BOOLEAN AS $$
BEGIN
    PERFORM pg_advisory_xact_lock(p_owner_id);

    -- INSERT ... SELECT inserts nothing unless the parent folder exists and belongs to the user
    INSERT INTO files (name, parent_id, owner_id, is_directory)
    SELECT p_name, id, p_owner_id, TRUE
    FROM files
    WHERE id = p_folder_id AND owner_id = p_owner_id AND is_directory = TRUE AND trashed_at IS NULL;

    IF NOT FOUND THEN
        RETURN FALSE;
    END IF;

    -- A size change of 0 leaves sizes as they are and only moves the ancestors' modified dates forward
    PERFORM update_ancestor_folder_sizes(p_owner_id, p_folder_id, 0);
    RETURN TRUE;
END;
$$ LANGUAGE plpgsql;

-- Stores an uploaded file in folder p_folder_id, first creating any folders in p_directory_names that do not exist
-- yet, then adds its size to every folder above it. Returns 'uploaded' or 'parent_not_found'. A file and a folder may
-- share a name, but two files may not: a taken file name raises unique_violation from unique_file_name_per_parent,
-- as does a concurrent request creating the same name, and the error rolls back everything done here
CREATE OR REPLACE FUNCTION upload_file(
    p_owner_id BIGINT,
    p_folder_id BIGINT,
    p_directory_names TEXT[],
    p_file_name TEXT,
    p_size BIGINT,
    p_mime_type TEXT,
    p_storage_key TEXT,
    p_modified_at TIMESTAMPTZ
)
RETURNS TEXT AS $$
DECLARE
    current_folder_id BIGINT;
    child_folder_id BIGINT;
    directory_name TEXT;
BEGIN
    PERFORM pg_advisory_xact_lock(p_owner_id);

    SELECT id INTO current_folder_id
    FROM files
    WHERE id = p_folder_id AND owner_id = p_owner_id AND is_directory = TRUE AND trashed_at IS NULL;

    IF current_folder_id IS NULL THEN
        RETURN 'parent_not_found';
    END IF;

    FOREACH directory_name IN ARRAY p_directory_names LOOP
        SELECT id INTO child_folder_id
        FROM files
        WHERE parent_id = current_folder_id
            AND owner_id = p_owner_id
            AND name = directory_name
            AND is_directory = TRUE
            AND trashed_at IS NULL;

        IF child_folder_id IS NULL THEN
            INSERT INTO files (name, parent_id, owner_id, is_directory)
            VALUES (directory_name, current_folder_id, p_owner_id, TRUE)
            RETURNING id INTO child_folder_id;
        END IF;

        current_folder_id := child_folder_id;
    END LOOP;

    INSERT INTO files (name, parent_id, owner_id, storage_key, size, mime_type, is_directory, modified_at)
    VALUES (p_file_name, current_folder_id, p_owner_id, p_storage_key, p_size, p_mime_type, FALSE,
            COALESCE(p_modified_at, CURRENT_TIMESTAMP));

    PERFORM update_ancestor_folder_sizes(p_owner_id, current_folder_id, p_size);
    RETURN 'uploaded';
END;
$$ LANGUAGE plpgsql;

-- Moves an item, and everything under it, to the trash. Items under it that are already in the trash keep their own
-- entry and deletion time. Returns FALSE when there is no such item, it is already trashed or it is the root folder
CREATE OR REPLACE FUNCTION trash_item(p_owner_id BIGINT, p_file_id BIGINT)
RETURNS BOOLEAN AS $$
DECLARE
    item RECORD;
BEGIN
    PERFORM pg_advisory_xact_lock(p_owner_id);

    SELECT parent_id, size INTO item
    FROM files
    WHERE id = p_file_id AND owner_id = p_owner_id AND parent_id IS NOT NULL AND trashed_at IS NULL;

    IF NOT FOUND THEN
        RETURN FALSE;
    END IF;

    WITH RECURSIVE subtree(id) AS (
        SELECT p_file_id

        UNION

        SELECT child.id
        FROM files child
        JOIN subtree ON child.parent_id = subtree.id
        WHERE child.owner_id = p_owner_id AND child.trashed_at IS NULL
    )
    UPDATE files
    SET trashed_at = CURRENT_TIMESTAMP,
        trash_root_id = p_file_id
    WHERE id IN (SELECT id FROM subtree) AND owner_id = p_owner_id;

    -- Folder sizes count only what is not in the trash
    PERFORM update_ancestor_folder_sizes(p_owner_id, item.parent_id, -item.size);
    RETURN TRUE;
END;
$$ LANGUAGE plpgsql;

-- Brings a trash entry back with everything that was deleted along with it. It returns to its old folder, or to the
-- root folder when that folder is itself in the trash. If its name is taken there, it gets a free one such as
-- "report (1).pdf". Only an item of the same kind takes a name: a folder may share one with a file. Returns
-- 'restored', 'not_found' or 'already_exists' (no free name among the first thousand)
CREATE OR REPLACE FUNCTION restore_item(p_owner_id BIGINT, p_file_id BIGINT)
RETURNS TEXT AS $$
DECLARE
    item RECORD;
    target_folder_id BIGINT;
    restored_name TEXT;
BEGIN
    PERFORM pg_advisory_xact_lock(p_owner_id);

    SELECT parent_id, name, size, is_directory INTO item
    FROM files
    WHERE id = p_file_id AND owner_id = p_owner_id AND trash_root_id = id;

    IF NOT FOUND THEN
        RETURN 'not_found';
    END IF;

    SELECT id INTO target_folder_id
    FROM files
    WHERE id = item.parent_id AND owner_id = p_owner_id AND is_directory = TRUE AND trashed_at IS NULL;

    IF target_folder_id IS NULL THEN
        SELECT id INTO target_folder_id
        FROM files
        WHERE owner_id = p_owner_id AND parent_id IS NULL AND is_directory = TRUE;

        IF target_folder_id IS NULL THEN
            RAISE EXCEPTION 'The user''s root folder is missing';
        END IF;
    END IF;

    SELECT candidate INTO restored_name
    FROM generate_series(0, 999) AS attempt,
        LATERAL numbered_name(item.name, item.is_directory, attempt) AS candidate
    WHERE NOT EXISTS (
        SELECT 1
        FROM files
        WHERE parent_id = target_folder_id
            AND owner_id = p_owner_id
            AND name = candidate
            AND is_directory = item.is_directory
            AND trashed_at IS NULL
    )
    ORDER BY attempt
    LIMIT 1;

    IF restored_name IS NULL THEN
        RETURN 'already_exists';
    END IF;

    UPDATE files
    SET parent_id = target_folder_id, name = restored_name, trashed_at = NULL, trash_root_id = NULL
    WHERE id = p_file_id AND owner_id = p_owner_id;

    UPDATE files
    SET trashed_at = NULL, trash_root_id = NULL
    WHERE trash_root_id = p_file_id AND owner_id = p_owner_id;

    PERFORM update_ancestor_folder_sizes(p_owner_id, target_folder_id, item.size);
    RETURN 'restored';
END;
$$ LANGUAGE plpgsql;

-- Permanently deletes trash entries of one user, with everything that was trashed along with them: only entry
-- p_root_id when it is given, otherwise every entry trashed before p_trashed_before, or the whole trash when that is
-- null too. An item inside a deleted folder that has a trash entry of its own (it was trashed before the folder) is
-- not deleted: it moves to the root folder and stays in the trash.
-- Returns how many entries were deleted and the stored files that went with them. Only the rows are deleted here:
-- the caller deletes the files on disk after the commit, so a crash in between leaves only files without rows,
-- which the stale upload cleanup removes
CREATE OR REPLACE FUNCTION purge_trash(
    p_owner_id BIGINT,
    p_root_id BIGINT,
    p_trashed_before TIMESTAMPTZ,
    OUT purged_items INTEGER,
    OUT purged_file_ids BIGINT[],
    OUT purged_storage_keys TEXT[]
) AS $$
DECLARE
    root_ids BIGINT[];
BEGIN
    PERFORM pg_advisory_xact_lock(p_owner_id);

    SELECT COALESCE(array_agg(id), '{}') INTO root_ids
    FROM files
    WHERE owner_id = p_owner_id
        AND trash_root_id = id
        AND (p_root_id IS NULL OR id = p_root_id)
        AND (p_trashed_before IS NULL OR trashed_at < p_trashed_before);

    purged_items := cardinality(root_ids);

    -- What is deleted: each entry and everything trashed along with it (trash_root_id points at it)
    SELECT COALESCE(array_agg(id ORDER BY id), '{}'), COALESCE(array_agg(storage_key ORDER BY id), '{}')
    INTO purged_file_ids, purged_storage_keys
    FROM files
    WHERE owner_id = p_owner_id AND trash_root_id = ANY(root_ids) AND is_directory = FALSE;

    IF purged_items = 0 THEN
        RETURN;
    END IF;

    -- Trash entries of their own that sit directly in a deleted folder move to the root folder, so the cascade
    -- below leaves them (and what was trashed with them) alone. A later restore puts them there
    UPDATE files
    SET parent_id = (SELECT id FROM files WHERE owner_id = p_owner_id AND parent_id IS NULL AND is_directory = TRUE)
    WHERE owner_id = p_owner_id
        AND trash_root_id = id
        AND NOT (id = ANY(root_ids))
        AND parent_id IN (SELECT id FROM files WHERE owner_id = p_owner_id AND trash_root_id = ANY(root_ids));

    -- ON DELETE CASCADE removes everything that was trashed along with the deleted entries
    DELETE FROM files
    WHERE id = ANY(root_ids) AND owner_id = p_owner_id AND trash_root_id = id;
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

        -- UNION, not UNION ALL, so a cycle in the parent links ends the walk instead of looping forever
        UNION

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
