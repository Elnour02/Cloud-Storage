package elnour.file;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import elnour.database.Database;

public class FileRepository {

    private final Database database;

    public FileRepository(Database database) {
        this.database = database;
    }

    public List<File> getFolderContents(long userId, List<Long> folderPath) throws SQLException {
        String sql = """
                SELECT id, name, size, is_directory, modified_at
                FROM files
                WHERE parent_id = ? AND owner_id = ?
                ORDER BY is_directory DESC, name
                """;

        try (Connection connection = database.getConnection()) {
            Long folderId = findFolderId(connection, userId, folderPath);
            if (folderId == null)
                return null;

            List<File> files = new ArrayList<>();

            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, folderId);
                statement.setLong(2, userId);

                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        files.add(new File(
                                resultSet.getLong("id"),
                                resultSet.getString("name"),
                                resultSet.getLong("size"),
                                resultSet.getBoolean("is_directory"),
                                resultSet.getObject("modified_at", OffsetDateTime.class)
                        ));
                    }
                }
            }

            return files;
        }
    }

    public boolean createFolder(long userId, List<Long> folderPath, String name) throws SQLException {
        String sql = """
                INSERT INTO files (name, parent_id, owner_id, is_directory)
                VALUES (?, ?, ?, TRUE)
                """;

        try (Connection connection = database.getConnection()) {
            Long parentId = findFolderId(connection, userId, folderPath);
            if (parentId == null)
                return false;

            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, name);
                statement.setLong(2, parentId);
                statement.setLong(3, userId);
                statement.executeUpdate();
            }

            return true;
        }
    }

    private Long findFolderId(Connection connection, long userId, List<Long> folderPath) throws SQLException {
        String findFolderSql = """
                SELECT id
                FROM files
                WHERE id = ? AND parent_id = ? AND owner_id = ? AND is_directory = TRUE
                """;

        Long folderId = findRootFolderId(connection, userId);
        if (folderId == null)
            return null;

        try (PreparedStatement statement = connection.prepareStatement(findFolderSql)) {
            for (Long childFolderId : folderPath) {
                statement.setLong(1, childFolderId);
                statement.setLong(2, folderId);
                statement.setLong(3, userId);

                try (ResultSet resultSet = statement.executeQuery()) {
                    if (!resultSet.next())
                        return null;
                    folderId = childFolderId;
                }
            }
        }

        return folderId;
    }

    private Long findRootFolderId(Connection connection, long userId) throws SQLException {
        String sql = """
                SELECT id
                FROM files
                WHERE owner_id = ? AND parent_id IS NULL AND is_directory = TRUE
                """;

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next())
                    return resultSet.getLong("id");
            }
        }

        return null;
    }

}
