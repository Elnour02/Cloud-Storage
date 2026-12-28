package io.github.elnour02.cloudstorage.file;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.elnour02.cloudstorage.database.Database;

public class FileRepository {

    public enum UploadResult {
        UPLOADED,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public record FolderPathEntry(long id, String name) {}

    public record DownloadEntry(String relativePath, String storageKey, String mimeType, boolean directory) {}

    public enum RestoreResult {
        RESTORED,
        NOT_FOUND,
        ALREADY_EXISTS
    }

    public record TrashedItem(File file, OffsetDateTime trashedAt) {}

    // A stored file removed from the database by a purge; its file on disk is deleted after the commit
    public record PurgedFile(long id, String storageKey) {}

    // purgedItems counts the trash entries (items the user deleted themselves) that were removed
    public record PurgeResult(int purgedItems, List<PurgedFile> files) {}

    private final Database database;

    public FileRepository(Database database) {
        this.database = database;
    }

    public List<File> getFolderContents(long userId, long folderId) throws SQLException {
        // LEFT JOIN so an existing but empty folder still yields one row (with null child columns);
        // no rows at all means the folder does not exist or belongs to another user
        String sql = """
                SELECT child.id AS child_id,
                       child.name,
                       child.size,
                       child.mime_type,
                       child.is_directory,
                       child.modified_at
                FROM files target
                LEFT JOIN files child ON child.parent_id = target.id AND child.owner_id = ? AND child.trashed_at IS NULL
                WHERE target.id = ? AND target.owner_id = ? AND target.is_directory = TRUE AND target.trashed_at IS NULL
                ORDER BY child.is_directory DESC, child.name
                """;

        try (Connection connection = database.getConnection()) {
            List<File> files = new ArrayList<>();

            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, userId);
                statement.setLong(2, folderId);
                statement.setLong(3, userId);

                try (ResultSet resultSet = statement.executeQuery()) {
                    boolean folderFound = false;
                    while (resultSet.next()) {
                        folderFound = true;
                        long childId = resultSet.getLong("child_id");
                        if (resultSet.wasNull())
                            continue;

                        files.add(new File(
                                childId,
                                resultSet.getString("name"),
                                resultSet.getLong("size"),
                                resultSet.getString("mime_type"),
                                resultSet.getBoolean("is_directory"),
                                resultSet.getObject("modified_at", OffsetDateTime.class)
                        ));
                    }

                    return folderFound ? files : null;
                }
            }
        }
    }

    public List<DownloadEntry> getDownloadTree(long userId, long fileId) throws SQLException {
        // First entry is the requested item itself; for a folder the rest is its whole subtree (see schema.sql)
        String sql = "SELECT relative_path, storage_key, mime_type, is_directory FROM get_download_tree(?, ?)";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, fileId);
            statement.setLong(2, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                List<DownloadEntry> entries = new ArrayList<>();
                while (resultSet.next()) {
                    entries.add(new DownloadEntry(
                            resultSet.getString("relative_path"),
                            resultSet.getString("storage_key"),
                            resultSet.getString("mime_type"),
                            resultSet.getBoolean("is_directory")
                    ));
                }
                return entries;
            }
        }
    }

    // A file (not a folder) in the user's trash, whether it is a trash entry or was trashed along with a folder
    public DownloadEntry getTrashedFile(long userId, long fileId) throws SQLException {
        String sql = """
                SELECT name, storage_key, mime_type
                FROM files
                WHERE id = ? AND owner_id = ? AND is_directory = FALSE AND trashed_at IS NOT NULL
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, fileId);
            statement.setLong(2, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next())
                    return null;
                return new DownloadEntry(resultSet.getString("name"), resultSet.getString("storage_key"), resultSet.getString("mime_type"), false);
            }
        }
    }

    // Used by the stale upload cleanup to tell orphaned files on disk apart from ones still in use.
    // Trashed files are included: their stored file must stay until the trash is purged
    public Set<String> getStoredFileKeys() throws SQLException {
        String sql = "SELECT storage_key FROM files WHERE storage_key IS NOT NULL AND is_directory = FALSE";
        Set<String> storageKeys = new HashSet<>();

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql);
            ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next())
                storageKeys.add(resultSet.getString("storage_key"));
        }

        return storageKeys;
    }

    public boolean createFolder(long userId, long folderId, String name) throws SQLException {
        // INSERT ... SELECT inserts nothing unless the parent folder exists and belongs to the user
        String sql = """
                INSERT INTO files (name, parent_id, owner_id, is_directory)
                SELECT ?, id, ?, TRUE
                FROM files
                WHERE id = ? AND owner_id = ? AND is_directory = TRUE AND trashed_at IS NULL
                """;

        try (Connection connection = database.getConnection()) {
            // One transaction: the new folder and the modified date of every folder above it change together
            connection.setAutoCommit(false);

            try {
                lockUserTree(connection, userId);

                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, name);
                    statement.setLong(2, userId);
                    statement.setLong(3, folderId);
                    statement.setLong(4, userId);
                    if (statement.executeUpdate() == 0) {
                        connection.rollback();
                        return false;
                    }
                }

                // A size change of 0 leaves sizes as they are and only bumps the ancestors' modified dates
                try (PreparedStatement statement = connection.prepareStatement("SELECT update_ancestor_folder_sizes(?, ?, 0)")) {
                    statement.setLong(1, userId);
                    statement.setLong(2, folderId);
                    statement.execute();
                }

                connection.commit();
                return true;
            }
            catch (SQLException e) {
                try {
                    connection.rollback();
                }
                catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        }
    }

    public boolean renameItem(long userId, long fileId, String name) throws SQLException {
        // Files keep their extension: the new name replaces only the part before the last dot. Names with no
        // dot, or only a leading/trailing one (e.g. .env), are replaced whole. The root folder cannot be renamed
        String sql = """
                UPDATE files
                SET name = CASE
                        WHEN is_directory THEN ?
                        WHEN position('.' in reverse(name)) > 1 AND position('.' in reverse(name)) < char_length(name)
                            THEN ? || substring(name from char_length(name) - position('.' in reverse(name)) + 1)
                        ELSE ?
                    END,
                    modified_at = CURRENT_TIMESTAMP
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL AND trashed_at IS NULL
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            statement.setString(2, name);
            statement.setString(3, name);
            statement.setLong(4, fileId);
            statement.setLong(5, userId);
            return statement.executeUpdate() > 0;
        }
    }

    public Boolean getItemIsDirectory(long userId, long fileId) throws SQLException {
        String sql = """
                SELECT is_directory
                FROM files
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL AND trashed_at IS NULL
                """;

        try (Connection connection = database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, fileId);
            statement.setLong(2, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getBoolean("is_directory") : null;
            }
        }
    }

    public String getItemName(long userId, long fileId) throws SQLException {
        String sql = """
                SELECT name
                FROM files
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL AND trashed_at IS NULL
                """;

        try (Connection connection = database.getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, fileId);
            statement.setLong(2, userId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getString("name") : null;
            }
        }
    }

    public UploadResult uploadFile(
            long userId,
            long folderId,
            List<String> directoryNames,
            String fileName,
            long size,
            String mimeType,
            String storageKey,
            Instant modifiedAt
    ) throws SQLException {
        try (Connection connection = database.getConnection()) {
            // One transaction: create any missing folders from the upload path, insert the file, then add its
            // size to every ancestor folder, so a failure leaves nothing half-applied
            connection.setAutoCommit(false);

            try {
                lockUserTree(connection, userId);

                String findDirectorySql = """
                        SELECT id
                        FROM files
                        WHERE id = ? AND owner_id = ? AND is_directory = TRUE AND trashed_at IS NULL
                        """;
                long currentFolderId;
                try (PreparedStatement statement = connection.prepareStatement(findDirectorySql)) {
                    statement.setLong(1, folderId);
                    statement.setLong(2, userId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            connection.rollback();
                            return UploadResult.PARENT_NOT_FOUND;
                        }
                        currentFolderId = resultSet.getLong("id");
                    }
                }

                for (String directoryName : directoryNames) {
                    Long existingDirectoryId = getChildDirectoryId(connection, userId, currentFolderId, directoryName);
                    if (existingDirectoryId != null) {
                        currentFolderId = existingDirectoryId;
                        continue;
                    }

                    if (childExists(connection, userId, currentFolderId, directoryName)) {
                        connection.rollback();
                        return UploadResult.ALREADY_EXISTS;
                    }

                    String insertDirectorySql = """
                            INSERT INTO files (name, parent_id, owner_id, is_directory)
                            VALUES (?, ?, ?, TRUE)
                            RETURNING id
                            """;
                    try (PreparedStatement statement = connection.prepareStatement(insertDirectorySql)) {
                        statement.setString(1, directoryName);
                        statement.setLong(2, currentFolderId);
                        statement.setLong(3, userId);
                        try (ResultSet resultSet = statement.executeQuery()) {
                            resultSet.next();
                            currentFolderId = resultSet.getLong("id");
                        }
                    }
                }

                if (childExists(connection, userId, currentFolderId, fileName)) {
                    connection.rollback();
                    return UploadResult.ALREADY_EXISTS;
                }

                String insertFileSql = """
                        INSERT INTO files (name, parent_id, owner_id, storage_key, size, mime_type, is_directory, modified_at)
                        VALUES (?, ?, ?, ?, ?, ?, FALSE, COALESCE(?::timestamptz, CURRENT_TIMESTAMP))
                        """;
                try (PreparedStatement statement = connection.prepareStatement(insertFileSql)) {
                    statement.setString(1, fileName);
                    statement.setLong(2, currentFolderId);
                    statement.setLong(3, userId);
                    statement.setString(4, storageKey);
                    statement.setLong(5, size);
                    statement.setString(6, mimeType);
                    // null falls back to the database's current time
                    statement.setObject(7, modifiedAt == null ? null : modifiedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
                    statement.executeUpdate();
                }

                try (PreparedStatement statement = connection.prepareStatement("SELECT update_ancestor_folder_sizes(?, ?, ?)")) {
                    statement.setLong(1, userId);
                    statement.setLong(2, currentFolderId);
                    statement.setLong(3, size);
                    statement.execute();
                }

                connection.commit();
                return UploadResult.UPLOADED;
            }
            catch (SQLException e) {
                try {
                    connection.rollback();
                }
                catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                // A concurrent request created the same name between the existence check and the insert
                if ("23505".equals(e.getSQLState()))
                    return UploadResult.ALREADY_EXISTS;
                throw e;
            }
        }
    }

    private Long getChildDirectoryId(Connection connection, long userId, long parentId, String name) throws SQLException {
        String sql = """
                SELECT id
                FROM files
                WHERE parent_id = ? AND owner_id = ? AND name = ? AND is_directory = TRUE AND trashed_at IS NULL
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, parentId);
            statement.setLong(2, userId);
            statement.setString(3, name);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong("id") : null;
            }
        }
    }

    private boolean childExists(Connection connection, long userId, long parentId, String name) throws SQLException {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM files
                    WHERE parent_id = ? AND owner_id = ? AND name = ? AND trashed_at IS NULL
                )
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, parentId);
            statement.setLong(2, userId);
            statement.setString(3, name);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    // Path from just below the root down to the parent of the given folder, as [id, name] pairs.
    // An empty list means the parent is the root folder. Returns null when the folder does not exist,
    // is not a directory, belongs to another user or is itself the root (which has no parent)
    public List<FolderPathEntry> getParentFolderPath(long userId, long folderId) throws SQLException {
        String sql = """
                WITH RECURSIVE ancestors(id, name, parent_id, depth, visited_ids) AS (
                    SELECT parent.id, parent.name, parent.parent_id, 0, ARRAY[target.id, parent.id]
                    FROM files target
                    JOIN files parent ON parent.id = target.parent_id AND parent.owner_id = ?
                    WHERE target.id = ? AND target.owner_id = ? AND target.is_directory = TRUE AND target.trashed_at IS NULL

                    UNION ALL

                    SELECT parent.id, parent.name, parent.parent_id, ancestors.depth + 1, ancestors.visited_ids || parent.id
                    FROM files parent
                    JOIN ancestors ON parent.id = ancestors.parent_id
                    WHERE parent.owner_id = ?
                      AND NOT parent.id = ANY(ancestors.visited_ids)
                )
                SELECT id, name, parent_id
                FROM ancestors
                ORDER BY depth DESC
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setLong(2, folderId);
            statement.setLong(3, userId);
            statement.setLong(4, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                List<FolderPathEntry> path = new ArrayList<>();
                boolean parentFound = false;
                while (resultSet.next()) {
                    parentFound = true;
                    // The root folder is not part of the browser path
                    if (resultSet.getObject("parent_id") == null)
                        continue;
                    path.add(new FolderPathEntry(resultSet.getLong("id"), resultSet.getString("name")));
                }
                return parentFound ? path : null;
            }
        }
    }

    public Long getRootFolderId(long userId) throws SQLException {
        String sql = """
                SELECT id
                FROM files
                WHERE owner_id = ? AND parent_id IS NULL AND is_directory = TRUE
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next())
                    return resultSet.getLong("id");
            }
        }

        return null;
    }

    // Every transaction that changes the shape of a user's tree (upload, new folder, trash, restore, purge)
    // takes this lock first, so for example an upload cannot add a file to a folder while it is being trashed.
    // It is released when the transaction ends
    private void lockUserTree(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
            statement.setLong(1, userId);
            statement.execute();
        }
    }

    // Moves an item, and everything under it, to the trash. The root folder cannot be trashed
    public boolean trashItem(long userId, long fileId) throws SQLException {
        try (Connection connection = database.getConnection()) {
            connection.setAutoCommit(false);

            try {
                lockUserTree(connection, userId);

                long parentId;
                long size;
                String findItemSql = """
                        SELECT parent_id, size
                        FROM files
                        WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL AND trashed_at IS NULL
                        """;
                try (PreparedStatement statement = connection.prepareStatement(findItemSql)) {
                    statement.setLong(1, fileId);
                    statement.setLong(2, userId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            connection.rollback();
                            return false;
                        }
                        parentId = resultSet.getLong("parent_id");
                        size = resultSet.getLong("size");
                    }
                }

                // Items under it that are already in the trash keep their own entry and deletion time
                String trashSql = """
                        WITH RECURSIVE subtree(id) AS (
                            SELECT ?::bigint

                            UNION

                            SELECT child.id
                            FROM files child
                            JOIN subtree ON child.parent_id = subtree.id
                            WHERE child.owner_id = ? AND child.trashed_at IS NULL
                        )
                        UPDATE files
                        SET trashed_at = CURRENT_TIMESTAMP,
                            trash_root_id = ?
                        WHERE id IN (SELECT id FROM subtree) AND owner_id = ?
                        """;
                try (PreparedStatement statement = connection.prepareStatement(trashSql)) {
                    statement.setLong(1, fileId);
                    statement.setLong(2, userId);
                    statement.setLong(3, fileId);
                    statement.setLong(4, userId);
                    statement.executeUpdate();
                }

                // Folder sizes count only what is not in the trash
                try (PreparedStatement statement = connection.prepareStatement("SELECT update_ancestor_folder_sizes(?, ?, ?)")) {
                    statement.setLong(1, userId);
                    statement.setLong(2, parentId);
                    statement.setLong(3, -size);
                    statement.execute();
                }

                connection.commit();
                return true;
            }
            catch (SQLException e) {
                rollback(connection, e);
                throw e;
            }
        }
    }

    // The items the user deleted themselves, most recently deleted first. Items deleted along with a folder
    // are not listed on their own
    public List<TrashedItem> getTrash(long userId) throws SQLException {
        String sql = """
                SELECT id, name, size, mime_type, is_directory, modified_at, trashed_at
                FROM files
                WHERE owner_id = ? AND trash_root_id = id
                ORDER BY trashed_at DESC, id DESC
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                List<TrashedItem> items = new ArrayList<>();
                while (resultSet.next()) {
                    items.add(new TrashedItem(
                            new File(
                                    resultSet.getLong("id"),
                                    resultSet.getString("name"),
                                    resultSet.getLong("size"),
                                    resultSet.getString("mime_type"),
                                    resultSet.getBoolean("is_directory"),
                                    resultSet.getObject("modified_at", OffsetDateTime.class)
                            ),
                            resultSet.getObject("trashed_at", OffsetDateTime.class)
                    ));
                }
                return items;
            }
        }
    }

    // Brings a trash entry back with everything that was deleted along with it. It returns to its old folder,
    // or to the root folder when that folder is itself in the trash. If its name is taken there, it gets a
    // free one such as "report (1).pdf"
    public RestoreResult restoreItem(long userId, long fileId) throws SQLException {
        try (Connection connection = database.getConnection()) {
            connection.setAutoCommit(false);

            try {
                lockUserTree(connection, userId);

                long originalParentId;
                String name;
                long size;
                boolean directory;
                String findItemSql = """
                        SELECT parent_id, name, size, is_directory
                        FROM files
                        WHERE id = ? AND owner_id = ? AND trash_root_id = id
                        """;
                try (PreparedStatement statement = connection.prepareStatement(findItemSql)) {
                    statement.setLong(1, fileId);
                    statement.setLong(2, userId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (!resultSet.next()) {
                            connection.rollback();
                            return RestoreResult.NOT_FOUND;
                        }
                        originalParentId = resultSet.getLong("parent_id");
                        name = resultSet.getString("name");
                        size = resultSet.getLong("size");
                        directory = resultSet.getBoolean("is_directory");
                    }
                }

                Long parentId = null;
                String findParentSql = """
                        SELECT id
                        FROM files
                        WHERE id = ? AND owner_id = ? AND is_directory = TRUE AND trashed_at IS NULL
                        """;
                try (PreparedStatement statement = connection.prepareStatement(findParentSql)) {
                    statement.setLong(1, originalParentId);
                    statement.setLong(2, userId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        if (resultSet.next())
                            parentId = resultSet.getLong("id");
                    }
                }
                if (parentId == null) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT id FROM files WHERE owner_id = ? AND parent_id IS NULL AND is_directory = TRUE")) {
                        statement.setLong(1, userId);
                        try (ResultSet resultSet = statement.executeQuery()) {
                            if (!resultSet.next())
                                throw new SQLException("The user's root folder is missing");
                            parentId = resultSet.getLong("id");
                        }
                    }
                }

                String restoredName = null;
                for (int attempt = 0; attempt < 1000; attempt++) {
                    String candidate = getRestoredName(name, directory, attempt);
                    if (!childExists(connection, userId, parentId, candidate)) {
                        restoredName = candidate;
                        break;
                    }
                }
                if (restoredName == null) {
                    connection.rollback();
                    return RestoreResult.ALREADY_EXISTS;
                }

                String restoreItemSql = """
                        UPDATE files
                        SET parent_id = ?, name = ?, trashed_at = NULL, trash_root_id = NULL
                        WHERE id = ? AND owner_id = ?
                        """;
                try (PreparedStatement statement = connection.prepareStatement(restoreItemSql)) {
                    statement.setLong(1, parentId);
                    statement.setString(2, restoredName);
                    statement.setLong(3, fileId);
                    statement.setLong(4, userId);
                    statement.executeUpdate();
                }

                String restoreContentsSql = """
                        UPDATE files
                        SET trashed_at = NULL, trash_root_id = NULL
                        WHERE trash_root_id = ? AND owner_id = ?
                        """;
                try (PreparedStatement statement = connection.prepareStatement(restoreContentsSql)) {
                    statement.setLong(1, fileId);
                    statement.setLong(2, userId);
                    statement.executeUpdate();
                }

                try (PreparedStatement statement = connection.prepareStatement("SELECT update_ancestor_folder_sizes(?, ?, ?)")) {
                    statement.setLong(1, userId);
                    statement.setLong(2, parentId);
                    statement.setLong(3, size);
                    statement.execute();
                }

                connection.commit();
                return RestoreResult.RESTORED;
            }
            catch (SQLException e) {
                rollback(connection, e);
                // A concurrent request took the chosen name between the check and the update
                if ("23505".equals(e.getSQLState()))
                    return RestoreResult.ALREADY_EXISTS;
                throw e;
            }
        }
    }

    // "name", then "name (1)", "name (2)", ...; a file keeps its extension after the number
    static String getRestoredName(String name, boolean directory, int attempt) {
        if (attempt == 0)
            return name;

        String baseName = name;
        String extension = "";
        int extensionSeparator = name.lastIndexOf('.');
        if (!directory && extensionSeparator > 0 && extensionSeparator < name.length() - 1) {
            baseName = name.substring(0, extensionSeparator);
            extension = name.substring(extensionSeparator);
        }

        // Shorten the base name so the result still fits the 255-character name limit
        String suffix = " (" + attempt + ")";
        int maxBaseLength = Math.max(0, 255 - suffix.length() - extension.codePointCount(0, extension.length()));
        if (baseName.codePointCount(0, baseName.length()) > maxBaseLength)
            baseName = baseName.substring(0, baseName.offsetByCodePoints(0, maxBaseLength));
        return baseName + suffix + extension;
    }

    // Permanently deletes trash entries of one user, with everything that was trashed along with them: only
    // entry rootId when it is given, otherwise every entry trashed before trashedBefore, or the whole trash when
    // that is null too. An item inside a deleted folder that has a trash entry of its own (it was trashed before
    // the folder) is not deleted: it moves to the root folder and stays in the trash.
    // The rows go first and the stored files are left to the caller, so a crash in between leaves only files
    // without rows, which the stale upload cleanup removes
    public PurgeResult purgeTrash(long userId, Long rootId, Instant trashedBefore) throws SQLException {
        try (Connection connection = database.getConnection()) {
            connection.setAutoCommit(false);

            try {
                lockUserTree(connection, userId);

                String findRootsSql = """
                        SELECT id
                        FROM files
                        WHERE owner_id = ?
                            AND trash_root_id = id
                            AND (?::bigint IS NULL OR id = ?::bigint)
                            AND (?::timestamptz IS NULL OR trashed_at < ?::timestamptz)
                        """;
                List<Long> rootIds = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(findRootsSql)) {
                    OffsetDateTime cutoff = trashedBefore == null ? null : trashedBefore.atOffset(ZoneOffset.UTC);
                    statement.setLong(1, userId);
                    statement.setObject(2, rootId, Types.BIGINT);
                    statement.setObject(3, rootId, Types.BIGINT);
                    statement.setObject(4, cutoff, Types.TIMESTAMP_WITH_TIMEZONE);
                    statement.setObject(5, cutoff, Types.TIMESTAMP_WITH_TIMEZONE);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        while (resultSet.next())
                            rootIds.add(resultSet.getLong("id"));
                    }
                }

                if (rootIds.isEmpty()) {
                    connection.rollback();
                    return new PurgeResult(0, List.of());
                }

                Array rootIdArray = connection.createArrayOf("bigint", rootIds.toArray());

                // What is deleted: each entry and everything trashed along with it (trash_root_id points at it)
                String findFilesSql = """
                        SELECT id, storage_key
                        FROM files
                        WHERE owner_id = ? AND trash_root_id = ANY(?) AND is_directory = FALSE
                        """;
                List<PurgedFile> files = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement(findFilesSql)) {
                    statement.setLong(1, userId);
                    statement.setArray(2, rootIdArray);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        while (resultSet.next())
                            files.add(new PurgedFile(resultSet.getLong("id"), resultSet.getString("storage_key")));
                    }
                }

                // Trash entries of their own that sit directly in a deleted folder move to the root folder, so the
                // cascade below leaves them (and what was trashed with them) alone. A later restore puts them there
                String rescueEntriesSql = """
                        UPDATE files
                        SET parent_id = (SELECT id FROM files WHERE owner_id = ? AND parent_id IS NULL AND is_directory = TRUE)
                        WHERE owner_id = ?
                            AND trash_root_id = id
                            AND NOT (id = ANY(?))
                            AND parent_id IN (SELECT id FROM files WHERE owner_id = ? AND trash_root_id = ANY(?))
                        """;
                try (PreparedStatement statement = connection.prepareStatement(rescueEntriesSql)) {
                    statement.setLong(1, userId);
                    statement.setLong(2, userId);
                    statement.setArray(3, rootIdArray);
                    statement.setLong(4, userId);
                    statement.setArray(5, rootIdArray);
                    statement.executeUpdate();
                }

                // ON DELETE CASCADE removes everything that was trashed along with the deleted entries
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM files WHERE id = ANY(?) AND owner_id = ? AND trash_root_id = id")) {
                    statement.setArray(1, rootIdArray);
                    statement.setLong(2, userId);
                    statement.executeUpdate();
                }

                connection.commit();
                return new PurgeResult(rootIds.size(), List.copyOf(files));
            }
            catch (SQLException e) {
                rollback(connection, e);
                throw e;
            }
        }
    }

    public List<Long> getUserIdsWithTrashBefore(Instant trashedBefore) throws SQLException {
        String sql = """
                SELECT DISTINCT owner_id
                FROM files
                WHERE trash_root_id = id AND trashed_at < ?
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, trashedBefore.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);

            try (ResultSet resultSet = statement.executeQuery()) {
                List<Long> userIds = new ArrayList<>();
                while (resultSet.next())
                    userIds.add(resultSet.getLong("owner_id"));
                return userIds;
            }
        }
    }

    private void rollback(Connection connection, SQLException error) {
        try {
            connection.rollback();
        }
        catch (SQLException rollbackError) {
            error.addSuppressed(rollbackError);
        }
    }

}
