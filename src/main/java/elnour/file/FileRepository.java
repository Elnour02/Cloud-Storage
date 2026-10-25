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

    public List<File> getRootFolderContents(long userId) throws SQLException {
        String sql = """
                SELECT child.name, child.size, child.is_directory, child.modified_at
                FROM files root
                JOIN files child ON child.parent_id = root.id AND child.owner_id = root.owner_id
                WHERE root.owner_id = ? AND root.parent_id IS NULL AND root.is_directory = TRUE
                ORDER BY child.is_directory DESC, child.name
                """;
        List<File> files = new ArrayList<>();

        try (Connection connection = database.getConnection();
            PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    files.add(new File(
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
