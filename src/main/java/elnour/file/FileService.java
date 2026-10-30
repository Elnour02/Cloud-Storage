package elnour.file;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import elnour.user.UserRepository;

public class FileService {

    public enum FolderCreationResult {
        CREATED,
        INVALID_NAME,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    private final FileRepository fileRepo;
    private final UserRepository userRepo;

    public FileService(FileRepository fileRepo, UserRepository userRepo) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
    }

    public ArrayList<Map<String, Object>> getFolderContents(String username, long folderId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        ArrayList<Map<String, Object>> files = new ArrayList<>();

        if (userId == null)
            return files;

        List<File> folderContents = fileRepo.getFolderContents(userId, folderId);
        if (folderContents == null)
            return null;

        for (File file : folderContents) {
            Map<String, Object> jsonFile = new LinkedHashMap<>();

            if (file.isDirectory())
                jsonFile.put("id", Long.toString(file.getId()));
            
            jsonFile.put("name", file.getName());
            jsonFile.put("size", file.getSize());
            jsonFile.put("isDirectory", file.isDirectory());
            jsonFile.put("modifiedAt", file.getModifiedAt().toString());
            files.add(jsonFile);
        }

        return files;
    }

    public Long getRootFolderId(String username) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        return userId == null ? null : fileRepo.getRootFolderId(userId);
    }

    public FolderCreationResult createFolder(String username, long folderId, String requestedName) throws SQLException {
        if (requestedName == null)
            return FolderCreationResult.INVALID_NAME;

        String name = requestedName.strip();
        Boolean validName = validateName(name);
        if (!validName)
            return FolderCreationResult.INVALID_NAME;

        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return FolderCreationResult.PARENT_NOT_FOUND;

        try {
            if (!fileRepo.createFolder(userId, folderId, name))
                return FolderCreationResult.PARENT_NOT_FOUND;

            return FolderCreationResult.CREATED;
        }
        catch (SQLException e) {
            if ("23505".equals(e.getSQLState()))
                return FolderCreationResult.ALREADY_EXISTS;
            throw e;
        }
    }

    private boolean validateName(String name) {
        return !name.isEmpty()
                && name.codePointCount(0, name.length()) <= 255
                && !name.equals(".")
                && !name.equals("..")
                && !name.contains("/")
                && !name.contains("\\")
                && !name.chars().anyMatch(Character::isISOControl);
    }

}
