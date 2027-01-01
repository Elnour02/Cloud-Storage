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

    // Creates a folder and moves every ancestor's modified date forward (see create_folder in schema.sql). Returns
    // false when the parent folder is not found; a folder of the same name throws a unique violation (23505)
    public boolean createFolder(long userId, long folderId, String name) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement("SELECT create_folder(?, ?, ?)")) {
            statement.setLong(1, userId);
            statement.setLong(2, folderId);
            statement.setString(3, name);

            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    public boolean renameItem(long userId, long fileId, String name) throws SQLException {
        // Files keep their extension (see file_extension in schema.sql): the new name replaces only the part before
        // it. The root folder cannot be renamed
        String sql = """
                UPDATE files
                SET name = ? || file_extension(name, is_directory),
                    modified_at = CURRENT_TIMESTAMP
                WHERE id = ? AND owner_id = ? AND parent_id IS NOT NULL AND trashed_at IS NULL
                """;

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            statement.setLong(2, fileId);
            statement.setLong(3, userId);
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

    // Creates any missing folders from the upload path, inserts the file and adds its size to every ancestor folder,
    // all in one transaction inside upload_file (see schema.sql)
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
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement("SELECT upload_file(?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setLong(1, userId);
            statement.setLong(2, folderId);
            statement.setArray(3, connection.createArrayOf("text", directoryNames.toArray()));
            statement.setString(4, fileName);
            statement.setLong(5, size);
            statement.setString(6, mimeType);
            statement.setString(7, storageKey);
            // null falls back to the database's current time
            statement.setObject(8, modifiedAt == null ? null : modifiedAt.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);

            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return switch (resultSet.getString(1)) {
                    case "uploaded" -> UploadResult.UPLOADED;
                    case "parent_not_found" -> UploadResult.PARENT_NOT_FOUND;
                    default -> throw new SQLException("Unexpected upload_file result");
                };
            }
        }
        catch (SQLException e) {
            // upload_file raises this when a name in the path is taken, and so does a concurrent request that
            // created the same name at the same time
            if ("23505".equals(e.getSQLState()))
                return UploadResult.ALREADY_EXISTS;
            throw e;
        }
    }

    // Path from just below the root down to the parent of the given folder, as [id, name] pairs (see
    // get_parent_folder_path in schema.sql). An empty list means the parent is the root folder. Returns null when
    // the folder does not exist, is not a directory, is trashed, belongs to another user or is itself the root
    public List<FolderPathEntry> getParentFolderPath(long userId, long folderId) throws SQLException {
        String sql = "SELECT id, name, parent_id FROM get_parent_folder_path(?, ?)";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, folderId);
            statement.setLong(2, userId);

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

    // Moves an item, and everything under it, to the trash (see trash_item in schema.sql). The root folder cannot be
    // trashed
    public boolean trashItem(long userId, long fileId) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement("SELECT trash_item(?, ?)")) {
            statement.setLong(1, userId);
            statement.setLong(2, fileId);

            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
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

    // Brings a trash entry back with everything that was deleted along with it, to its old folder or the root folder,
    // under a free name such as "report (1).pdf" if its own is taken (see restore_item in schema.sql)
    public RestoreResult restoreItem(long userId, long fileId) throws SQLException {
        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement("SELECT restore_item(?, ?)")) {
            statement.setLong(1, userId);
            statement.setLong(2, fileId);

            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return switch (resultSet.getString(1)) {
                    case "restored" -> RestoreResult.RESTORED;
                    case "not_found" -> RestoreResult.NOT_FOUND;
                    case "already_exists" -> RestoreResult.ALREADY_EXISTS;
                    default -> throw new SQLException("Unexpected restore_item result");
                };
            }
        }
        catch (SQLException e) {
            // A rename, which does not take the tree lock, took the chosen name at the same time
            if ("23505".equals(e.getSQLState()))
                return RestoreResult.ALREADY_EXISTS;
            throw e;
        }
    }

    // Permanently deletes trash entries of one user: only entry rootId when it is given, otherwise every entry
    // trashed before trashedBefore, or the whole trash when that is null too (see purge_trash in schema.sql).
    // Only the rows are deleted: the caller deletes the returned stored files after this returns
    public PurgeResult purgeTrash(long userId, Long rootId, Instant trashedBefore) throws SQLException {
        String sql = "SELECT purged_items, purged_file_ids, purged_storage_keys FROM purge_trash(?, ?, ?)";

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            statement.setObject(2, rootId, Types.BIGINT);
            statement.setObject(3, trashedBefore == null ? null : trashedBefore.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);

            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                Long[] fileIds = (Long[]) resultSet.getArray("purged_file_ids").getArray();
                String[] storageKeys = (String[]) resultSet.getArray("purged_storage_keys").getArray();

                List<PurgedFile> files = new ArrayList<>();
                for (int i = 0; i < fileIds.length; i++)
                    files.add(new PurgedFile(fileIds[i], storageKeys[i]));
                return new PurgeResult(resultSet.getInt("purged_items"), List.copyOf(files));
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

}
