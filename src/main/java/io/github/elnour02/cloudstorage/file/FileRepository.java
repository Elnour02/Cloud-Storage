package io.github.elnour02.cloudstorage.file;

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
                LEFT JOIN files child ON child.parent_id = target.id AND child.owner_id = ?
                WHERE target.id = ? AND target.owner_id = ? AND target.is_directory = TRUE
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

    // Used by the stale upload cleanup to tell orphaned files on disk apart from ones still in use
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
                WHERE id = ? AND owner_id = ? AND is_directory = TRUE
                """;

        try (Connection connection = database.getConnection()) {
            // One transaction: the new folder and the modified date of every folder above it change together
            connection.setAutoCommit(false);

            try {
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
                        WHEN position('.' in name) > 1 AND position('.' in reverse(name)) > 1
                            THEN ? || substring(name from char_length(name) - position('.' in reverse(name)) + 1)
                        ELSE ?
                    END,
                    modified_at = CURRENT_TIMESTAMP
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL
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
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL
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
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL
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
            // size to the user's usage and every ancestor folder, so a failure leaves nothing half-applied
            connection.setAutoCommit(false);

            try {
                String findDirectorySql = """
                        SELECT id
                        FROM files
                        WHERE id = ? AND owner_id = ? AND is_directory = TRUE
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

                try (PreparedStatement statement = connection.prepareStatement("UPDATE users SET storage_used = storage_used + ? WHERE id = ?")) {
                    statement.setLong(1, size);
                    statement.setLong(2, userId);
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
                WHERE parent_id = ? AND owner_id = ? AND name = ? AND is_directory = TRUE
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
                    WHERE parent_id = ? AND owner_id = ? AND name = ?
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
                    WHERE target.id = ? AND target.owner_id = ? AND target.is_directory = TRUE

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

}
