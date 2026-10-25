package elnour.file;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import elnour.user.UserRepository;

public class FileService {

    private final FileRepository fileRepo;
    private final UserRepository userRepo;

    public FileService(FileRepository fileRepo, UserRepository userRepo) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
    }

    public ArrayList<Map<String, Object>> getUserRootContents(String username) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        ArrayList<Map<String, Object>> files = new ArrayList<>();

        if (userId == null)
            return files;

        for (File file : fileRepo.getRootFolderContents(userId)) {
            Map<String, Object> jsonFile = new LinkedHashMap<>();
            jsonFile.put("name", file.getName());
            jsonFile.put("size", file.getSize());
            jsonFile.put("isDirectory", file.isDirectory());
            jsonFile.put("modifiedAt", file.getModifiedAt().toString());
            files.add(jsonFile);
        }

        return files;
    }

}
