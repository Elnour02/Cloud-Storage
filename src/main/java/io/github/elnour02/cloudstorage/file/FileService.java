package io.github.elnour02.cloudstorage.file;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.tika.Tika;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.user.UserRepository;

public class FileService {

    public enum FolderCreationResult {
        CREATED,
        INVALID_NAME,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public enum UploadResult {
        UPLOADED,
        INVALID_PATH,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public record Download(Path path, String fileName, String contentType, boolean temporary) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            if (temporary)
                Files.deleteIfExists(path);
        }
    }

    private static final Pattern STORED_UPLOAD_FILE_NAME =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?:\\.[A-Za-z0-9]{1,32})?");

    private final FileRepository fileRepo;
    private final UserRepository userRepo;
    private final Config config;
    private final Tika tika;

    public FileService(FileRepository fileRepo, UserRepository userRepo, Config config) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
        this.config = config;
        this.tika = new Tika();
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

            jsonFile.put("id", Long.toString(file.getId()));
            jsonFile.put("name", file.getName());
            jsonFile.put("size", file.getSize());
            jsonFile.put("mimeType", file.isDirectory() ? null : getSafeMimeType(file.getMimeType()));
            jsonFile.put("isDirectory", file.isDirectory());
            jsonFile.put("modifiedAt", file.getModifiedAt().toString());
            files.add(jsonFile);
        }

        return files;
    }

    public Download createDownload(String username, long fileId) throws SQLException, IOException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        List<FileRepository.DownloadEntry> entries = fileRepo.getDownloadTree(userId, fileId);
        if (entries.isEmpty())
            return null;

        FileRepository.DownloadEntry root = entries.get(0);
        Path storageRoot = config.getStoragePath();
        if (!root.directory()) {
            Path filePath = resolveStoredFile(storageRoot, root.storageKey());
            return new Download(filePath, root.relativePath(), getSafeMimeType(root.mimeType()), false);
        }

        String rootName = validateArchivePath(root.relativePath());
        String archiveRootName = rootName.replace(':', '_');
        Files.createDirectories(storageRoot);
        Path zipPath = Files.createTempFile(storageRoot, ".download-", ".zip");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
                for (FileRepository.DownloadEntry entry : entries) {
                    String relativePath = validateArchivePath(entry.relativePath());
                    relativePath = archiveRootName + relativePath.substring(rootName.length());
                    String entryName = entry.directory() ? relativePath + "/" : relativePath;
                    zip.putNextEntry(new ZipEntry(entryName));
                    if (!entry.directory()) {
                        Path filePath = resolveStoredFile(storageRoot, entry.storageKey());
                        try (InputStream input = Files.newInputStream(filePath)) {
                            input.transferTo(zip);
                        }
                    }
                    zip.closeEntry();
                }
            }
            return new Download(zipPath, root.relativePath() + ".zip", "application/zip", true);
        }
        catch (IOException | IllegalArgumentException e) {
            try {
                Files.deleteIfExists(zipPath);
            }
            catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    public Download createPreview(String username, long fileId) throws SQLException, IOException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        List<FileRepository.DownloadEntry> entries = fileRepo.getDownloadTree(userId, fileId);
        if (entries.isEmpty() || entries.get(0).directory())
            return null;

        FileRepository.DownloadEntry file = entries.get(0);
        return new Download(
                resolveStoredFile(config.getStoragePath(), file.storageKey()),
                file.relativePath(),
                normalizeMimeType(file.mimeType()),
                false
        );
    }

    private Path resolveStoredFile(Path storageRoot, String storageKey) throws IOException {
        if (storageKey == null || storageKey.isEmpty())
            throw new IOException("The stored file has no storage key");

        Path keyPath;
        try {
            keyPath = Path.of(storageKey);
        }
        catch (InvalidPathException e) {
            throw new IOException("The stored file has an invalid storage key", e);
        }
        if (keyPath.isAbsolute() || keyPath.getNameCount() != 1)
            throw new IOException("The stored file has an invalid storage key");

        Path normalizedRoot = storageRoot.toAbsolutePath().normalize();
        Path filePath = normalizedRoot.resolve(keyPath).normalize();
        if (!filePath.startsWith(normalizedRoot))
            throw new IOException("The stored file is outside the storage directory");

        Path realRoot = normalizedRoot.toRealPath();
        Path realFile = filePath.toRealPath();
        if (!realFile.startsWith(realRoot) || !Files.isRegularFile(realFile))
            throw new IOException("The stored file is not available");
        return realFile;
    }

    private String validateArchivePath(String relativePath) throws IOException {
        if (relativePath == null)
            throw new IOException("The folder contains an invalid file name");
        String[] segments = relativePath.split("/", -1);
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..") || segment.contains("\\") || segment.chars().anyMatch(Character::isISOControl))
                throw new IOException("The folder contains an invalid file name");
        }
        return String.join("/", segments);
    }

    private String getSafeMimeType(String mimeType) {
        return mimeType != null && mimeType.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+") ? mimeType : "application/octet-stream";
    }

    private String normalizeMimeType(String mimeType) {
        String safeMimeType = getSafeMimeType(mimeType);
        return safeMimeType.startsWith("text/") ? "text/plain" : safeMimeType;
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

    public int deleteStaleUploadArtifacts(Instant olderThan) throws SQLException, IOException {
        Path storagePath = config.getStoragePath();
        if (Files.notExists(storagePath))
            return 0;
        if (!Files.isDirectory(storagePath))
            throw new IOException("Storage path is not a directory: " + storagePath);

        Set<String> storedFileKeys = fileRepo.getStoredFileKeys();
        int deletedFiles = 0;

        try (var files = Files.list(storagePath)) {
            try {
                var iterator = files.iterator();
                while (iterator.hasNext()) {
                    Path file = iterator.next();
                    String fileName = file.getFileName().toString();
                    boolean temporaryUpload = fileName.startsWith(".upload-") && fileName.endsWith(".tmp");
                    
                    if (!temporaryUpload && !STORED_UPLOAD_FILE_NAME.matcher(fileName).matches())
                        continue;
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        continue;
                    if (!Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(olderThan))
                        continue;
                    if (!temporaryUpload && storedFileKeys.contains(fileName))
                        continue;

                    if (Files.deleteIfExists(file))
                        deletedFiles++;
                }
            }
            catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        return deletedFiles;
    }

    public UploadResult uploadFile(
            String username,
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

        String storageKey = UUID.randomUUID() + getStorageExtension(fileName);
        Path temporaryFile = null;
        Path storedFile = null;
        String storedMimeType;

        try {
            Files.createDirectories(config.getStoragePath());
            temporaryFile = Files.createTempFile(config.getStoragePath(), ".upload-", ".tmp");
            try (OutputStream output = Files.newOutputStream(temporaryFile)) {
                copyExact(content, output, contentLength);
            }
            storedMimeType = detectMimeType(temporaryFile, fileName, mimeType);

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

    private String detectMimeType(Path filePath, String fileName, String declaredMimeType) throws IOException {
        String detectedMimeType;
        try (InputStream input = Files.newInputStream(filePath)) {
            detectedMimeType = tika.detect(input, fileName);
        }

        return normalizeMimeType("application/octet-stream".equals(detectedMimeType) ? declaredMimeType : detectedMimeType);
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
