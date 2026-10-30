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

    public List<File> getFolderContents(long userId, long folderId) throws SQLException {
        String sql = """
                SELECT child.id AS child_id, child.name, child.size, child.is_directory, child.modified_at
                FROM files target
                LEFT JOIN files child
                ON child.parent_id = target.id AND child.owner_id = ?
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
                                resultSet.getBoolean("is_directory"),
                                resultSet.getObject("modified_at", OffsetDateTime.class)
                        ));
                    }

                    return folderFound ? files : null;
                }
            }
        }
    }

    public boolean createFolder(long userId, long folderId, String name) throws SQLException {
        String sql = """
                INSERT INTO files (name, parent_id, owner_id, is_directory)
                SELECT ?, id, ?, TRUE
                FROM files
                WHERE id = ? AND owner_id = ? AND is_directory = TRUE
                """;

        try (Connection connection = database.getConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, name);
                statement.setLong(2, userId);
                statement.setLong(3, folderId);
                statement.setLong(4, userId);
                return statement.executeUpdate() > 0;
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
