package elnour.file;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import elnour.user.UserRepository;

public class FileService {

    private final FileRepository fileRepo;
    private final UserRepository userRepo;

    public FileService(FileRepository fileRepo, UserRepository userRepo) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
    }

    public ArrayList<Map<String, Object>> getFolderContents(String username, List<Long> folderPath) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        ArrayList<Map<String, Object>> files = new ArrayList<>();

        if (userId == null)
            return files;

        List<File> folderContents = fileRepo.getFolderContents(userId, folderPath);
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

}
