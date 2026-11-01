package elnour.file;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import elnour.config.Config;
import elnour.user.UserRepository;

public class FileService {

    public enum FolderCreationResult {
        CREATED,
        INVALID_NAME,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public enum UploadResult {
        UPLOADED,
        INVALID_BATCH,
        INVALID_PATH,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    private final FileRepository fileRepo;
    private final UserRepository userRepo;
    private final Config config;

    public FileService(FileRepository fileRepo, UserRepository userRepo, Config config) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
        this.config = config;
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

    public UUID createUploadBatch(String username) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        return userId == null ? null : fileRepo.createUploadBatch(userId);
    }

    public boolean finalizeUploadBatch(String username, UUID batchId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        return userId != null && fileRepo.finalizeUploadBatch(userId, batchId);
    }

    public UploadResult uploadFile(
            String username,
            UUID batchId,
            Long requestedFolderId,
            String relativePath,
            InputStream content,
            int contentLength,
            String mimeType
    ) throws SQLException, IOException {
        if (relativePath == null || relativePath.isEmpty() || contentLength < 0 || contentLength > config.getMaxUploadFileSize())
            return UploadResult.INVALID_PATH;

        String[] pathSegments = relativePath.split("/", -1);
        if (pathSegments.length == 0 || pathSegments.length > 100)
            return UploadResult.INVALID_PATH;

        List<String> directoryNames = new ArrayList<>();
        for (int i = 0; i < pathSegments.length - 1; i++) {
            if (!validateName(pathSegments[i]))
                return UploadResult.INVALID_PATH;
            directoryNames.add(pathSegments[i]);
        }

        String fileName = pathSegments[pathSegments.length - 1];
        if (!validateName(fileName))
            return UploadResult.INVALID_PATH;

        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return UploadResult.PARENT_NOT_FOUND;

        Long folderId = requestedFolderId == null ? fileRepo.getRootFolderId(userId) : requestedFolderId;
        if (folderId == null)
            return UploadResult.PARENT_NOT_FOUND;

        String storedMimeType = mimeType != null && mimeType.length() <= 255 ? mimeType : null;
        String storageKey = UUID.randomUUID() + getStorageExtension(fileName);
        Path temporaryFile = null;
        Path storedFile = null;

        try {
            Files.createDirectories(config.getStoragePath());
            temporaryFile = Files.createTempFile(config.getStoragePath(), ".upload-", ".tmp");
            try (OutputStream output = Files.newOutputStream(temporaryFile)) {
                copyExact(content, output, contentLength);
            }

            storedFile = config.getStoragePath().resolve(storageKey);
            try {
                Files.move(temporaryFile, storedFile, StandardCopyOption.ATOMIC_MOVE);
            }
            catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, storedFile);
            }
            temporaryFile = null;

            FileRepository.UploadResult repositoryResult = fileRepo.uploadFile(
                    userId,
                    batchId,
                    folderId,
                    directoryNames,
                    fileName,
                    contentLength,
                    storedMimeType,
                    storageKey
            );
            if (repositoryResult != FileRepository.UploadResult.UPLOADED) {
                Files.deleteIfExists(storedFile);
                return switch (repositoryResult) {
                    case BATCH_NOT_ACTIVE -> UploadResult.INVALID_BATCH;
                    case ALREADY_EXISTS -> UploadResult.ALREADY_EXISTS;
                    case PARENT_NOT_FOUND -> UploadResult.PARENT_NOT_FOUND;
                    case UPLOADED -> throw new IllegalStateException("Unexpected upload result");
                };
            }

            return UploadResult.UPLOADED;
        }
        catch (SQLException | IOException e) {
            if (storedFile != null) {
                try {
                    Files.deleteIfExists(storedFile);
                }
                catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }
            throw e;
        }
        finally {
            if (temporaryFile != null)
                Files.deleteIfExists(temporaryFile);
        }
    }

    private void copyExact(InputStream input, OutputStream output, int contentLength) throws IOException {
        byte[] buffer = new byte[8192];
        int remaining = contentLength;
        while (remaining > 0) {
            int bytesRead = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (bytesRead == -1)
                throw new EOFException("Incomplete upload request body");
            if (bytesRead == 0)
                continue;
            output.write(buffer, 0, bytesRead);
            remaining -= bytesRead;
        }
    }

    private String getStorageExtension(String fileName) {
        int extensionSeparator = fileName.lastIndexOf('.');
        if (extensionSeparator <= 0 || extensionSeparator == fileName.length() - 1)
            return "";

        String extension = fileName.substring(extensionSeparator + 1);
        return extension.length() <= 32 && extension.matches("[A-Za-z0-9]+") ? fileName.substring(extensionSeparator) : "";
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
