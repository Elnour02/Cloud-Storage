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
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.TimeZone;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.tika.Tika;
import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.mov.QuickTimeDirectory;
import com.drew.metadata.mp4.Mp4Directory;
import oshi.SystemInfo;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.user.UserRepository;

public class FileService {

    public enum FolderCreationResult {
        CREATED,
        INVALID_NAME,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public enum RenameResult {
        RENAMED,
        INVALID_NAME,
        FILE_NOT_FOUND,
        ALREADY_EXISTS
    }

    public enum UploadResult {
        UPLOADED,
        INVALID_PATH,
        PARENT_NOT_FOUND,
        ALREADY_EXISTS
    }

    public enum RestoreResult {
        RESTORED,
        NOT_FOUND,
        ALREADY_EXISTS
    }

    public sealed interface DownloadSource permits Download, FolderDownload {}

    public record ArchiveEntry(String name, Path file) {}

    public record FolderDownload(String fileName, List<ArchiveEntry> entries) implements DownloadSource {}

    public record Download(Path path, String fileName, String contentType, boolean temporary) implements AutoCloseable, DownloadSource {
        @Override
        public void close() throws IOException {
            if (temporary)
                Files.deleteIfExists(path);
        }
    }

    public record Thumbnail(Path path, boolean temporary) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            if (temporary)
                Files.deleteIfExists(path);
        }
    }

    // Names this service gives stored files (UUID plus optional extension); cleanup never deletes anything else
    private static final Pattern STORED_UPLOAD_FILE_NAME =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?:\\.[A-Za-z0-9]{1,32})?");
    // Thumbnails are cached as .thumbnails/<fileId>.jpg
    private static final Pattern CACHED_THUMBNAIL_FILE_NAME = Pattern.compile("[1-9]\\d*\\.jpg");

    private final FileRepository fileRepo;
    private final UserRepository userRepo;
    private final Config config;
    private final Tika tika;
    // Thumbnail generations in progress, so concurrent requests for one file share a single ffmpeg run
    private final ConcurrentHashMap<Path, CompletableFuture<Path>> thumbnailRequests;
    private final Semaphore thumbnailPermits;
    private final Duration trashRetention;

    public FileService(FileRepository fileRepo, UserRepository userRepo, Config config) {
        this.fileRepo = fileRepo;
        this.userRepo = userRepo;
        this.config = config;
        this.tika = new Tika();
        thumbnailRequests = new ConcurrentHashMap<>();
        trashRetention = Duration.ofDays(config.getTrashRetentionDays());
        int cpuCores = Math.min(new SystemInfo().getHardware().getProcessor().getPhysicalProcessorCount(), Runtime.getRuntime().availableProcessors());
        // ffmpeg is CPU-heavy, so at most half the cores generate thumbnails at once
        int maxConcurrentThumbnails = Math.max(1, cpuCores / 2);
        thumbnailPermits = new Semaphore(maxConcurrentThumbnails, true);

        System.out.println("Maximum concurrent thumbnail generations: " + maxConcurrentThumbnails);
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

    public UploadResult uploadFile(
            String username,
            Long requestedFolderId,
            String relativePath,
            InputStream content,
            long contentLength,
            String mimeType,
            Instant clientModifiedAt
    ) throws SQLException, IOException {
        Instant modifiedAt = clientModifiedAt;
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
            // Write the body to a temporary file, then move it to its final name before the database insert.
            // If the insert fails the stored file is deleted again; if the server dies in between, the daily
            // stale upload cleanup removes it
            temporaryFile = Files.createTempFile(config.getStoragePath(), ".upload-", ".tmp");
            try (OutputStream output = Files.newOutputStream(temporaryFile)) {
                copyExact(content, output, contentLength);
            }
            storedMimeType = detectMimeType(temporaryFile, fileName, mimeType);
            Instant captureTime = readCaptureTime(temporaryFile, storedMimeType);
            if (captureTime != null)
                modifiedAt = captureTime;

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
                    storageKey,
                    modifiedAt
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

    public DownloadSource createDownload(String username, long fileId) throws SQLException, IOException {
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
        // ':' is not allowed in Windows file names, so it is replaced in the archive's top-level folder
        String archiveRootName = rootName.replace(':', '_');
        // Resolve every stored file before streaming starts: once the response headers are sent,
        // a missing file can no longer be reported as an error response
        List<ArchiveEntry> archiveEntries = new ArrayList<>(entries.size());
        for (FileRepository.DownloadEntry entry : entries) {
            String relativePath = validateArchivePath(entry.relativePath());
            relativePath = archiveRootName + relativePath.substring(rootName.length());
            if (entry.directory())
                archiveEntries.add(new ArchiveEntry(relativePath + "/", null));
            else
                archiveEntries.add(new ArchiveEntry(relativePath, resolveStoredFile(storageRoot, entry.storageKey())));
        }
        return new FolderDownload(root.relativePath() + ".zip", List.copyOf(archiveEntries));
    }

    // Streams the zip straight into the response, without building it in memory or a temporary file
    public void writeArchive(FolderDownload download, OutputStream out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ArchiveEntry entry : download.entries()) {
                zip.putNextEntry(new ZipEntry(entry.name()));
                if (entry.file() != null) {
                    try (InputStream input = Files.newInputStream(entry.file())) {
                        input.transferTo(zip);
                    }
                }
                zip.closeEntry();
            }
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

    public Thumbnail createThumbnail(String username, long fileId) throws SQLException, IOException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        List<FileRepository.DownloadEntry> entries = fileRepo.getDownloadTree(userId, fileId);
        if (entries.isEmpty() || entries.get(0).directory())
            return null;

        return createThumbnail(entries.get(0), fileId);
    }

    // Thumbnail of a file in the trash, so the trash can show what an image or video is before it is deleted
    // permanently. Live files are refused here, as trashed ones are by createThumbnail
    public Thumbnail createTrashThumbnail(String username, long fileId) throws SQLException, IOException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        FileRepository.DownloadEntry file = fileRepo.getTrashedFile(userId, fileId);
        return file == null ? null : createThumbnail(file, fileId);
    }

    // Breadcrumb path of the folder's parent as [{id, name}, ...]; empty when the parent is the root.
    // Null when the folder is not found or is the root itself
    public ArrayList<Map<String, Object>> getParentFolderPath(String username, long folderId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return null;

        List<FileRepository.FolderPathEntry> path = fileRepo.getParentFolderPath(userId, folderId);
        if (path == null)
            return null;

        ArrayList<Map<String, Object>> segments = new ArrayList<>();
        for (FileRepository.FolderPathEntry entry : path) {
            Map<String, Object> segment = new LinkedHashMap<>();
            segment.put("id", Long.toString(entry.id()));
            segment.put("name", entry.name());
            segments.add(segment);
        }
        return segments;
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

    public RenameResult renameItem(String username, long fileId, String requestedName) throws SQLException {
        if (requestedName == null)
            return RenameResult.INVALID_NAME;

        String name = requestedName.strip();
        if (!validateName(name))
            return RenameResult.INVALID_NAME;

        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return RenameResult.FILE_NOT_FOUND;

        try {
            Boolean isDirectory = fileRepo.getItemIsDirectory(userId, fileId);
            if (isDirectory == null)
                return RenameResult.FILE_NOT_FOUND;
            // A rename never changes a file's extension. The client sends the new name without it, and the repository
            // adds the existing one back, so the new name may contain dots (".settings" + ".json"). A file without an
            // extension keeps the whole new name, so that name must not create one ("README" cannot become "readme.md")
            if (!isDirectory) {
                String existingName = fileRepo.getItemName(userId, fileId);
                String existingExtension = getFileExtension(existingName);
                if (existingExtension.isEmpty() && !getFileExtension(name).isEmpty())
                    return RenameResult.INVALID_NAME;
                if (name.codePointCount(0, name.length()) + existingExtension.codePointCount(0, existingExtension.length()) > 255)
                    return RenameResult.INVALID_NAME;
            }

            if (!fileRepo.renameItem(userId, fileId, name))
                return RenameResult.FILE_NOT_FOUND;

            return RenameResult.RENAMED;
        }
        catch (SQLException e) {
            if ("23505".equals(e.getSQLState()))
                return RenameResult.ALREADY_EXISTS;
            // 22001 = string_data_right_truncation: the name plus extension is longer than the column allows
            if ("22001".equals(e.getSQLState()))
                return RenameResult.INVALID_NAME;
            throw e;
        }
    }

    public long getTrashRetentionDays() {
        return trashRetention.toDays();
    }

    public boolean trashItem(String username, long fileId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        return userId != null && fileRepo.trashItem(userId, fileId);
    }

    public ArrayList<Map<String, Object>> getTrash(String username) throws SQLException {
        ArrayList<Map<String, Object>> items = new ArrayList<>();
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return items;

        for (FileRepository.TrashedItem item : fileRepo.getTrash(userId)) {
            File file = item.file();
            Map<String, Object> jsonItem = new LinkedHashMap<>();
            jsonItem.put("id", Long.toString(file.getId()));
            jsonItem.put("name", file.getName());
            jsonItem.put("size", file.getSize());
            jsonItem.put("mimeType", file.isDirectory() ? null : getSafeMimeType(file.getMimeType()));
            jsonItem.put("isDirectory", file.isDirectory());
            jsonItem.put("modifiedAt", file.getModifiedAt().toString());
            jsonItem.put("trashedAt", item.trashedAt().toString());
            jsonItem.put("expiresAt", item.trashedAt().plus(trashRetention).toString());
            items.add(jsonItem);
        }
        return items;
    }

    public RestoreResult restoreItem(String username, long fileId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return RestoreResult.NOT_FOUND;

        return switch (fileRepo.restoreItem(userId, fileId)) {
            case RESTORED -> RestoreResult.RESTORED;
            case NOT_FOUND -> RestoreResult.NOT_FOUND;
            case ALREADY_EXISTS -> RestoreResult.ALREADY_EXISTS;
        };
    }

    // Permanently deletes one trash entry; false when it is not in the user's trash
    public boolean deleteFromTrash(String username, long fileId) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return false;

        FileRepository.PurgeResult result = fileRepo.purgeTrash(userId, fileId, null);
        deleteStoredFiles(result.files());
        return result.purgedItems() > 0;
    }

    // Permanently deletes everything in the user's trash and returns how many entries were removed
    public int emptyTrash(String username) throws SQLException {
        Long userId = userRepo.getUserIdByUsername(username);
        if (userId == null)
            return 0;

        FileRepository.PurgeResult result = fileRepo.purgeTrash(userId, null, null);
        deleteStoredFiles(result.files());
        return result.purgedItems();
    }

    // Daily job: permanently deletes trash entries older than the trash retention, one user at a time
    public int purgeExpiredTrash() throws SQLException {
        Instant trashedBefore = Instant.now().minus(trashRetention);
        int purgedItems = 0;
        for (long userId : fileRepo.getUserIdsWithTrashBefore(trashedBefore)) {
            FileRepository.PurgeResult result = fileRepo.purgeTrash(userId, null, trashedBefore);
            deleteStoredFiles(result.files());
            purgedItems += result.purgedItems();
        }
        return purgedItems;
    }

    // Removes leftovers of failed or interrupted uploads: temporary upload files, and stored files without
    // a database row (a file is moved into place before its row is inserted). Only files older than
    // olderThan are touched, so uploads in progress are never affected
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

    // Thumbnails are touched on every use, so this removes only ones not served since olderThan
    public int deleteExpiredThumbnails(Instant olderThan) throws IOException {
        Path storagePath = config.getStoragePath();
        Path thumbnailDirectory = storagePath.resolve(".thumbnails");

        int deletedFiles = 0;
        
        if (Files.notExists(thumbnailDirectory, LinkOption.NOFOLLOW_LINKS))
            return deletedFiles;
        if (!Files.isDirectory(thumbnailDirectory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Thumbnail cache path is not a directory: " + thumbnailDirectory);

        try (var thumbnails = Files.list(thumbnailDirectory)) {
            try {
                var iterator = thumbnails.iterator();
                while (iterator.hasNext()) {
                    Path thumbnail = iterator.next();
                    String fileName = thumbnail.getFileName().toString();

                    if (!CACHED_THUMBNAIL_FILE_NAME.matcher(fileName).matches())
                        continue;
                    if (!Files.isRegularFile(thumbnail, LinkOption.NOFOLLOW_LINKS))
                        continue;
                    if (!Files.getLastModifiedTime(thumbnail, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(olderThan))
                        continue;

                    if (Files.deleteIfExists(thumbnail))
                        deletedFiles++;
                }
            }
            catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        return deletedFiles;
    }

    private Thumbnail createThumbnail(FileRepository.DownloadEntry file, long fileId) throws IOException {
        if (file.mimeType() == null)
            return null;

        String mimeType = getSafeMimeType(file.mimeType());
        if (!mimeType.startsWith("image/") && !mimeType.startsWith("video/"))
            return null;

        Path sourcePath = resolveStoredFile(config.getStoragePath(), file.storageKey());
        return createCachedThumbnail(sourcePath, fileId);
    }

    // Used for images as well as videos. Package-private so tests can replace the ffmpeg call
    void generateVideoThumbnail(Path videoPath, Path thumbnailPath) throws IOException {
        try {
            thumbnailPermits.acquire();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting to generate a video thumbnail", e);
        }

        try {
            runFfmpeg(videoPath, thumbnailPath);
        }
        finally {
            thumbnailPermits.release();
        }
    }

    private void runFfmpeg(Path videoPath, Path thumbnailPath) throws IOException {
        Process process = new ProcessBuilder(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel", "error",
                // Read local files only, so a crafted media file (e.g. a playlist) cannot make ffmpeg fetch URLs
                "-protocol_whitelist", "file",
                "-i", videoPath.toString(),
                "-frames:v", "1",
                // Fill a 192x192 square and crop the overflow, keeping the center of the frame
                "-vf", "scale=192:192:force_original_aspect_ratio=increase,crop=192:192",
                "-threads", "1",
                "-q:v", "3",
                "-y", thumbnailPath.toString()
        )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();

        boolean finished;
        try {
            finished = process.waitFor(30, TimeUnit.SECONDS);
        }
        catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while generating a video thumbnail", e);
        }

        if (!finished) {
            process.destroyForcibly();
            throw new IOException("Timed out generating a video thumbnail");
        }
        if (process.exitValue() != 0)
            throw new IOException("FFmpeg failed to generate a video thumbnail");
        if (!Files.isRegularFile(thumbnailPath) || Files.size(thumbnailPath) == 0)
            throw new IOException("FFmpeg produced an empty video thumbnail");
    }

    private Thumbnail createCachedThumbnail(Path sourcePath, long fileId) throws IOException {
        Path thumbnailDirectory = config.getStoragePath().resolve(".thumbnails");
        Path thumbnailPath = thumbnailDirectory.resolve(fileId + ".jpg");
        if (isCachedThumbnail(thumbnailPath))
            return new Thumbnail(thumbnailPath, false);

        // The first request for a thumbnail registers a future and generates it; concurrent requests
        // for the same file wait on that future instead of starting their own ffmpeg run
        CompletableFuture<Path> pendingRequest = new CompletableFuture<>();
        CompletableFuture<Path> activeRequest = thumbnailRequests.putIfAbsent(thumbnailPath, pendingRequest);
        if (activeRequest != null) {
            Path cachedThumbnail = awaitThumbnailRequest(activeRequest);
            touchCachedThumbnail(cachedThumbnail);
            return new Thumbnail(cachedThumbnail, false);
        }

        try {
            // Another request may have finished generating it between the first check and registering ours
            if (isCachedThumbnail(thumbnailPath)) {
                pendingRequest.complete(thumbnailPath);
                return new Thumbnail(thumbnailPath, false);
            }

            Files.createDirectories(thumbnailDirectory);
            // Generate into a temporary file and move it into place, so readers never see a partial JPEG
            Path temporaryThumbnail = Files.createTempFile(thumbnailDirectory, ".thumbnail-", ".jpg");
            try {
                generateVideoThumbnail(sourcePath, temporaryThumbnail);
                try {
                    Files.move(
                            temporaryThumbnail,
                            thumbnailPath,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING
                    );
                }
                catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporaryThumbnail, thumbnailPath, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            catch (IOException | RuntimeException e) {
                try {
                    Files.deleteIfExists(temporaryThumbnail);
                }
                catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
                throw e;
            }

            pendingRequest.complete(thumbnailPath);
            return new Thumbnail(thumbnailPath, false);
        }
        catch (IOException | RuntimeException e) {
            pendingRequest.completeExceptionally(e);
            throw e;
        }
        finally {
            thumbnailRequests.remove(thumbnailPath, pendingRequest);
        }
    }

    private boolean isCachedThumbnail(Path thumbnailPath) throws IOException {
        if (!Files.isRegularFile(thumbnailPath) || Files.size(thumbnailPath) == 0)
            return false;
        touchCachedThumbnail(thumbnailPath);
        return true;
    }

    // The modification time records the last use, which deleteExpiredThumbnails relies on
    private void touchCachedThumbnail(Path thumbnailPath) throws IOException {
        Files.setLastModifiedTime(thumbnailPath, FileTime.from(Instant.now()));
    }

    private Path awaitThumbnailRequest(CompletableFuture<Path> request) throws IOException {
        try {
            return request.get();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for a video thumbnail", e);
        }
        catch (ExecutionException e) {
            if (e.getCause() instanceof IOException ioException)
                throw ioException;
            if (e.getCause() instanceof RuntimeException runtimeException)
                throw runtimeException;
            throw new IOException("Unable to create video thumbnail", e.getCause());
        }
    }

    // Defense in depth against a bad storage key: it must be a single file name, and its real path
    // (after resolving symlinks) must stay inside the storage directory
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

    // Rejects path segments that could escape the target folder when the zip is extracted (zip slip)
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

    // MIME types end up in response headers, so anything that is not a plain type/subtype token is replaced
    private String getSafeMimeType(String mimeType) {
        return mimeType != null && mimeType.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+") ? mimeType : "application/octet-stream";
    }

    // Serve all text/* as text/plain, so uploaded HTML or JavaScript is shown as text and never rendered
    private String normalizeMimeType(String mimeType) {
        String safeMimeType = getSafeMimeType(mimeType);
        return safeMimeType.startsWith("text/") ? "text/plain" : safeMimeType;
    }

    // Runs after the rows are gone, so a failure here is only logged: the stale upload cleanup removes any
    // stored file that is left behind, and the thumbnail cleanup any thumbnail
    private void deleteStoredFiles(List<FileRepository.PurgedFile> files) {
        if (files.isEmpty())
            return;

        Path storagePath = config.getStoragePath();
        Path thumbnailDirectory = storagePath.resolve(".thumbnails");
        for (FileRepository.PurgedFile file : files) {
            try {
                if (file.storageKey() != null && STORED_UPLOAD_FILE_NAME.matcher(file.storageKey()).matches())
                    Files.deleteIfExists(storagePath.resolve(file.storageKey()));
                Files.deleteIfExists(thumbnailDirectory.resolve(file.id() + ".jpg"));
            }
            catch (IOException e) {
                System.err.println("Delete purged file error: " + e);
            }
        }
    }

    // Trust the detected content type over the browser's; use the declared type only when detection finds nothing specific
    private String detectMimeType(Path filePath, String fileName, String declaredMimeType) throws IOException {
        String detectedMimeType;
        try (InputStream input = Files.newInputStream(filePath)) {
            detectedMimeType = tika.detect(input, fileName);
        }

        return normalizeMimeType("application/octet-stream".equals(detectedMimeType) ? declaredMimeType : detectedMimeType);
    }

    // Photos exported by apps such as macOS Photos carry the export time as their file timestamp,
    // so prefer the capture time embedded in image/video metadata when one is present
    private Instant readCaptureTime(Path filePath, String mimeType) {
        if (mimeType == null || !(mimeType.startsWith("image/") || mimeType.startsWith("video/")))
            return null;

        Metadata metadata;
        try {
            metadata = ImageMetadataReader.readMetadata(filePath.toFile());
        }
        catch (Exception e) {
            return null;
        }

        TimeZone defaultTimeZone = TimeZone.getDefault();
        List<Date> candidates = new ArrayList<>();
        for (ExifSubIFDDirectory directory : metadata.getDirectoriesOfType(ExifSubIFDDirectory.class)) {
            candidates.add(directory.getDateOriginal(defaultTimeZone));
            candidates.add(directory.getDateDigitized(defaultTimeZone));
        }
        for (QuickTimeDirectory directory : metadata.getDirectoriesOfType(QuickTimeDirectory.class))
            candidates.add(directory.getDate(QuickTimeDirectory.TAG_CREATION_TIME));
        for (Mp4Directory directory : metadata.getDirectoriesOfType(Mp4Directory.class))
            candidates.add(directory.getDate(Mp4Directory.TAG_CREATION_TIME));

        Instant now = Instant.now();
        for (Date candidate : candidates) {
            if (candidate == null)
                continue;
            Instant captureTime = candidate.toInstant();
            // Unset video creation times decode to 1904 and unset EXIF dates are rejected by the parser
            if (captureTime.isAfter(Instant.EPOCH) && !captureTime.isAfter(now))
                return captureTime;
        }
        return null;
    }

    private void copyExact(InputStream input, OutputStream output, long contentLength) throws IOException {
        byte[] buffer = new byte[8192];
        long remaining = contentLength;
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

    // Stored files keep the original extension only if it is short and alphanumeric, so storage keys stay safe file names
    private String getStorageExtension(String fileName) {
        String extension = getFileExtension(fileName);
        if (extension.isEmpty())
            return "";

        String extensionName = extension.substring(1);
        return extensionName.length() <= 32 && extensionName.matches("[A-Za-z0-9]+") ? extension : "";
    }

    private String getFileExtension(String fileName) {
        if (fileName == null)
            return "";

        int extensionSeparator = fileName.lastIndexOf('.');
        if (extensionSeparator <= 0 || extensionSeparator == fileName.length() - 1)
            return "";
        return fileName.substring(extensionSeparator);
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
