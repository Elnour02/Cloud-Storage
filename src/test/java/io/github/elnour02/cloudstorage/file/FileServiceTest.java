package io.github.elnour02.cloudstorage.file;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.EOFException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.file.FileRepository.DownloadEntry;
import io.github.elnour02.cloudstorage.user.UserRepository;

class FileServiceTest {

    private FileRepository fileRepository;
    private UserRepository userRepository;
    private Config config;
    private FileService fileService;

    @BeforeEach
    void setUp() {
        fileRepository = mock(FileRepository.class);
        userRepository = mock(UserRepository.class);
        config = mock(Config.class);
        fileService = new FileService(fileRepository, userRepository, config);
    }

    @Test
    void getFolderContentsReturnsJsonShapeAndSanitizesMimeType() throws Exception {
        OffsetDateTime modified = OffsetDateTime.parse("2026-01-02T03:04:05Z");
        File directory = new File(10, "photos", 0, null, true, modified);
        File document = new File(11, "notes.txt", 12, "not a mime", false, modified);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getFolderContents(42L, 7L)).thenReturn(List.of(directory, document));

        List<Map<String, Object>> contents = fileService.getFolderContents("alice", 7L);

        assertEquals(2, contents.size());
        assertEquals("10", contents.get(0).get("id"));
        assertEquals("photos", contents.get(0).get("name"));
        assertTrue((Boolean) contents.get(0).get("isDirectory"));
        assertNull(contents.get(0).get("mimeType"));
        assertEquals("11", contents.get(1).get("id"));
        assertEquals("application/octet-stream", contents.get(1).get("mimeType"));
        assertEquals(modified.toString(), contents.get(1).get("modifiedAt"));
    }

    @Test
    void getFolderContentsReturnsEmptyListForUnknownUser() throws Exception {
        when(userRepository.getUserIdByUsername("missing")).thenReturn(null);

        assertTrue(fileService.getFolderContents("missing", 1L).isEmpty());
        verifyNoInteractions(fileRepository);
    }

    @Test
    void createFolderRejectsInvalidNamesWithoutRepositoryInteractions() throws Exception {
        String[] invalidNames = {null, "", " ", ".", "..", "nested/folder", "nested\\folder", "line\nbreak", "x".repeat(256)};

        for (String name : invalidNames)
            assertEquals(FileService.FolderCreationResult.INVALID_NAME, fileService.createFolder("alice", 1L, name));

        verifyNoInteractions(userRepository, fileRepository);
    }

    @Test
    void createFolderMapsParentAndDuplicateResults() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.createFolder(42L, 1L, "missing-parent")).thenReturn(false);
        when(fileRepository.createFolder(42L, 1L, "existing")).thenThrow(new SQLException("duplicate", "23505"));

        assertEquals(FileService.FolderCreationResult.PARENT_NOT_FOUND, fileService.createFolder("alice", 1L, "missing-parent"));
        assertEquals(FileService.FolderCreationResult.ALREADY_EXISTS, fileService.createFolder("alice", 1L, "existing"));
    }

    @Test
    void createFolderCreatesValidFolderUnderExistingParent() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.createFolder(42L, 5L, "photos")).thenReturn(true);

        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder("alice", 5L, "  photos  "));
    }

    @Test
    void renameItemRejectsInvalidNamesWithoutRepositoryInteractions() throws Exception {
        String[] invalidNames = {null, "", " ", ".", "..", "nested/folder", "nested\\folder", "line\nbreak", "x".repeat(256)};

        for (String name : invalidNames)
            assertEquals(FileService.RenameResult.INVALID_NAME, fileService.renameItem("alice", 1L, name));

        verifyNoInteractions(userRepository, fileRepository);
    }

    @Test
    void renameItemMapsMissingAndDuplicateResults() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(false);
        when(fileRepository.renameItem(42L, 1L, "missing")).thenReturn(false);
        when(fileRepository.renameItem(42L, 1L, "existing")).thenThrow(new SQLException("duplicate", "23505"));

        assertEquals(FileService.RenameResult.FILE_NOT_FOUND, fileService.renameItem("alice", 1L, "missing"));
        assertEquals(FileService.RenameResult.ALREADY_EXISTS, fileService.renameItem("alice", 1L, "existing"));
    }

    @Test
    void renameItemRejectsNamesThatExceedDatabaseLimitAfterPreservingExtension() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(false);
        when(fileRepository.renameItem(42L, 1L, "x")).thenThrow(new SQLException("name too long", "22001"));

        assertEquals(FileService.RenameResult.INVALID_NAME, fileService.renameItem("alice", 1L, "x"));
    }

    @Test
    void renameItemIncludesPreservedExtensionInNameLimit() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(false);
        when(fileRepository.getItemName(42L, 1L)).thenReturn("original.txt");

        assertEquals(FileService.RenameResult.INVALID_NAME, fileService.renameItem("alice", 1L, "x".repeat(252)));
        verify(fileRepository, never()).renameItem(anyLong(), anyLong(), anyString());
    }

    @Test
    void renameItemAllowsPeriodsWhenTheFileKeepsItsExtension() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(false);
        when(fileRepository.getItemName(42L, 1L)).thenReturn(".config.json");
        when(fileRepository.renameItem(42L, 1L, ".settings")).thenReturn(true);
        when(fileRepository.renameItem(42L, 1L, "photo.png")).thenReturn(true);

        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 1L, ".settings"));
        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 1L, "photo.png"));
        verify(fileRepository).renameItem(42L, 1L, ".settings");
        verify(fileRepository).renameItem(42L, 1L, "photo.png");
    }

    @Test
    void renameItemDoesNotLetAFileWithoutExtensionGainOne() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(false);
        when(fileRepository.getItemName(42L, 1L)).thenReturn(".env");
        when(fileRepository.renameItem(42L, 1L, ".secrets")).thenReturn(true);
        when(fileRepository.renameItem(42L, 1L, "notes.")).thenReturn(true);

        assertEquals(FileService.RenameResult.INVALID_NAME, fileService.renameItem("alice", 1L, "readme.md"));
        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 1L, ".secrets"));
        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 1L, "notes."));
        verify(fileRepository, never()).renameItem(42L, 1L, "readme.md");
    }

    @Test
    void renameItemAllowsPeriodsForFolders() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 1L)).thenReturn(true);
        when(fileRepository.renameItem(42L, 1L, "new.name")).thenReturn(true);

        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 1L, "new.name"));
        verify(fileRepository).renameItem(42L, 1L, "new.name");
    }

    @Test
    void renameItemUpdatesNameForOwnedItem() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getItemIsDirectory(42L, 5L)).thenReturn(false);
        when(fileRepository.renameItem(42L, 5L, "renamed")).thenReturn(true);

        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem("alice", 5L, "  renamed  "));
        verify(fileRepository).renameItem(42L, 5L, "renamed");
    }

    @Test
    void uploadFileRejectsInvalidPathsAndSizesBeforeLookups(@TempDir Path tempDir) throws Exception {
        when(config.getMaxUploadFileSize()).thenReturn(10);

        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile("alice", 1L, null, new ByteArrayInputStream(new byte[0]), 0, null, null));
        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile("alice", 1L, "", new ByteArrayInputStream(new byte[0]), 0, null, null));
        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile("alice", 1L, "file.txt", new ByteArrayInputStream(new byte[0]), -1, null, null));
        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile("alice", 1L, "file.txt", new ByteArrayInputStream(new byte[11]), 11, null, null));
        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile("alice", 1L, "../file.txt", new ByteArrayInputStream(new byte[0]), 0, null, null));
        assertEquals(FileService.UploadResult.INVALID_PATH, fileService.uploadFile(
            "alice", 1L, "a/".repeat(101) + "file.txt", new ByteArrayInputStream(new byte[0]), 0, null, null));

        verifyNoInteractions(userRepository, fileRepository);
    }

    @Test
    void uploadFileWritesAndStoresFileAndReturnsUploaded(@TempDir Path tempDir) throws Exception {
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        Instant modifiedAt = Instant.parse("2023-11-14T22:13:20Z");
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getRootFolderId(42L)).thenReturn(7L);
        when(fileRepository.uploadFile(
            eq(42L), eq(7L), eq(List.of()), eq("hello.txt"), eq(5L),anyString(), anyString(), any())).thenReturn(FileRepository.UploadResult.UPLOADED);

        FileService.UploadResult result = fileService.uploadFile("alice", null, "hello.txt", new ByteArrayInputStream(bytes), bytes.length, "text/plain", modifiedAt);

        assertEquals(FileService.UploadResult.UPLOADED, result);
        ArgumentCaptor<String> storageKey = ArgumentCaptor.forClass(String.class);
        verify(fileRepository).uploadFile(eq(42L), eq(7L), eq(List.of()), eq("hello.txt"), eq(5L), eq("text/plain"), storageKey.capture(), eq(modifiedAt));
        assertTrue(storageKey.getValue().matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.txt"));
        assertArrayEquals(bytes, Files.readAllBytes(tempDir.resolve(storageKey.getValue())));
    }

    @Test
    void uploadFilePrefersExifCaptureTimeOverClientModifiedTime(@TempDir Path tempDir) throws Exception {
        byte[] bytes = jpegWithExifDateOriginal("2023:06:15 14:30:00", "+02:00");
        when(config.getMaxUploadFileSize()).thenReturn(1000);
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getRootFolderId(42L)).thenReturn(7L);
        when(fileRepository.uploadFile(anyLong(), anyLong(), anyList(), anyString(), anyLong(), anyString(), anyString(), any()))
                .thenReturn(FileRepository.UploadResult.UPLOADED);

        FileService.UploadResult result = fileService.uploadFile(
                "alice", null, "photo.jpg", new ByteArrayInputStream(bytes), bytes.length, "image/jpeg", Instant.now());

        assertEquals(FileService.UploadResult.UPLOADED, result);
        verify(fileRepository).uploadFile(eq(42L), eq(7L), eq(List.of()), eq("photo.jpg"), eq((long) bytes.length),
                eq("image/jpeg"), anyString(), eq(Instant.parse("2023-06-15T12:30:00Z")));
    }

    @Test
    void uploadFileThrowsAndCleansTemporaryFileForIncompleteInput(@TempDir Path tempDir) throws Exception {
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getRootFolderId(42L)).thenReturn(7L);

        assertThrows(EOFException.class, () -> fileService.uploadFile(
                "alice", null, "short.txt",
                new ByteArrayInputStream(new byte[] { 1, 2, 3 }), 5, "text/plain", null
        ));

        verify(fileRepository, never()).uploadFile(
                anyLong(), anyLong(), anyList(), anyString(),
                anyLong(), anyString(), anyString(), any()
        );
        try (var entries = Files.list(tempDir)) {
            assertFalse(entries.findFirst().isPresent());
        }
    }

    @Test
    void uploadFileDeletesStoredFileWhenRepositoryReportsDuplicate(@TempDir Path tempDir) throws Exception {
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        when(config.getMaxUploadFileSize()).thenReturn(100);
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getRootFolderId(42L)).thenReturn(7L);
        when(fileRepository.uploadFile(
                eq(42L), eq(7L), eq(List.of("folder")), eq("hello.txt"), eq(5L),
                anyString(), anyString(), isNull()
        )).thenReturn(FileRepository.UploadResult.ALREADY_EXISTS);

        assertEquals(FileService.UploadResult.ALREADY_EXISTS, fileService.uploadFile(
                "alice", null, "folder/hello.txt", new ByteArrayInputStream(bytes), bytes.length, "text/plain", null));

        try (var entries = Files.list(tempDir)) {
            assertFalse(entries.findFirst().isPresent());
        }
    }

    @Test
    void createDownloadReturnsRegularFileAndPermanentDownload(@TempDir Path tempDir) throws Exception {
        byte[] bytes = { 1, 2, 3 };
        String key = "550e8400-e29b-41d4-a716-446655440000.bin";
        Files.write(tempDir.resolve(key), bytes);
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 11L)).thenReturn(List.of(new DownloadEntry("archive.bin", key, "application/octet-stream", false)));

        try (FileService.Download download = (FileService.Download) fileService.createDownload("alice", 11L)) {
            assertNotNull(download);
            assertEquals("archive.bin", download.fileName());
            assertEquals("application/octet-stream", download.contentType());
            assertFalse(download.temporary());
            assertArrayEquals(bytes, Files.readAllBytes(download.path()));
        }
        assertTrue(Files.exists(tempDir.resolve(key)));
    }

    @Test
    void createDownloadRejectsUnsafeStorageKey(@TempDir Path tempDir) throws Exception {
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 11L)).thenReturn(List.of(new DownloadEntry("archive.bin", "../outside.bin", "application/octet-stream", false)));

        assertThrows(IOException.class, () -> fileService.createDownload("alice", 11L));
    }

    @Test
    void createDownloadStreamsFolderZipWithoutTemporaryFile(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440001.txt";
        Files.writeString(tempDir.resolve(key), "nested contents");
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 12L)).thenReturn(List.of(
                new DownloadEntry("Photos", null, null, true),
                new DownloadEntry("Photos/nested.txt", key, "text/plain", false)
        ));

        FileService.FolderDownload download = (FileService.FolderDownload) fileService.createDownload("alice", 12L);
        assertEquals("Photos.zip", download.fileName());

        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        fileService.writeArchive(download, archive);

        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive.toByteArray()))) {
            ZipEntry folder = zip.getNextEntry();
            assertEquals("Photos/", folder.getName());
            ZipEntry file = zip.getNextEntry();
            assertEquals("Photos/nested.txt", file.getName());
            assertEquals("nested contents", new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }

        try (var entries = Files.list(tempDir)) {
            assertTrue(entries.noneMatch(path -> path.getFileName().toString().endsWith(".zip")));
        }
    }

    @Test
    void createDownloadRejectsFolderWithMissingStoredFileBeforeStreaming(@TempDir Path tempDir) throws Exception {
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 12L)).thenReturn(List.of(
                new DownloadEntry("Photos", null, null, true),
                new DownloadEntry("Photos/missing.txt", "550e8400-e29b-41d4-a716-446655440009.txt", "text/plain", false)
        ));

        assertThrows(IOException.class, () -> fileService.createDownload("alice", 12L));
    }

    @Test
    void createDownloadRejectsUnsafeArchiveNames(@TempDir Path tempDir) throws Exception {
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 12L)).thenReturn(List.of(new DownloadEntry("../Photos", null, null, true)));

        assertThrows(IOException.class, () -> fileService.createDownload("alice", 12L));
    }

    @Test
    void createPreviewNormalizesTextMimeTypeAndRejectsDirectories(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440002.txt";
        Files.writeString(tempDir.resolve(key), "preview");
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 20L)).thenReturn(List.of(new DownloadEntry("preview.txt", key, "text/html", false)));
        when(fileRepository.getDownloadTree(42L, 21L)).thenReturn(List.of(new DownloadEntry("folder", null, null, true)));

        FileService.Download preview = fileService.createPreview("alice", 20L);
        assertNotNull(preview);
        assertEquals("text/plain", preview.contentType());
        assertFalse(preview.temporary());

        assertNull(fileService.createPreview("alice", 21L));
    }

    @Test
    void createTrashThumbnailUsesTrashedFileAndSharesCache(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440004.jpg";
        Files.writeString(tempDir.resolve(key), "image");
        AtomicInteger generationCount = new AtomicInteger();
        FileService service = new FileService(fileRepository, userRepository, config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                Files.write(destination, new byte[] { 9 });
                generationCount.incrementAndGet();
            }
        };
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getTrashedFile(42L, 30L)).thenReturn(new DownloadEntry("beach.jpg", key, "image/jpeg", false));
        when(fileRepository.getTrashedFile(42L, 31L)).thenReturn(new DownloadEntry("notes.pdf", "notes.pdf", "application/pdf", false));
        when(fileRepository.getTrashedFile(42L, 32L)).thenReturn(null);

        assertEquals(tempDir.resolve(".thumbnails/30.jpg"), service.createTrashThumbnail("alice", 30L).path());
        assertEquals(tempDir.resolve(".thumbnails/30.jpg"), service.createTrashThumbnail("alice", 30L).path());
        assertNull(service.createTrashThumbnail("alice", 31L));
        assertNull(service.createTrashThumbnail("alice", 32L));
        assertEquals(1, generationCount.get());
        verify(fileRepository, never()).getDownloadTree(anyLong(), anyLong());
    }

    @Test
    void createVideoThumbnailCachesGeneratedThumbnailAndRejectsNonVideo(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440003.mp4";
        Path videoPath = Files.writeString(tempDir.resolve(key), "video");
        byte[] thumbnailBytes = { 1, 2, 3 };
        AtomicInteger generationCount = new AtomicInteger();
        // Replace the ffmpeg call: the test needs no ffmpeg install and can count how often generation runs
        FileService service = new FileService(fileRepository, userRepository, config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                assertEquals(videoPath.toRealPath(), source);
                Files.write(destination, thumbnailBytes);
                generationCount.incrementAndGet();
            }
        };
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 22L)).thenReturn(List.of(new DownloadEntry("clip.mp4", key, "video/mp4", false)));
        when(fileRepository.getDownloadTree(42L, 23L)).thenReturn(List.of(new DownloadEntry("notes.pdf", "notes.pdf", "application/pdf", false)));

        Path firstThumbnail = service.createThumbnail("alice", 22L).path();
        Path secondThumbnail = service.createThumbnail("alice", 22L).path();

        assertEquals(tempDir.resolve(".thumbnails/22.jpg"), firstThumbnail);
        assertEquals(firstThumbnail, secondThumbnail);
        assertArrayEquals(thumbnailBytes, Files.readAllBytes(firstThumbnail));
        assertNull(service.createThumbnail("alice", 23L));
        assertEquals(1, generationCount.get());
    }

    @Test
    void cachedThumbnailUseRefreshesLastModifiedTime(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440006.png";
        Path imagePath = Files.writeString(tempDir.resolve(key), "image");
        AtomicInteger generationCount = new AtomicInteger();
        FileService service = new FileService(fileRepository, userRepository, config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                assertEquals(imagePath.toRealPath(), source);
                Files.write(destination, new byte[] { (byte) generationCount.incrementAndGet() });
            }
        };
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 26L))
                .thenReturn(List.of(new DownloadEntry("photo.png", key, "image/png", false)));

        Path thumbnail = service.createThumbnail("alice", 26L).path();
        Files.setLastModifiedTime(thumbnail, FileTime.from(Instant.now().minusSeconds(172800)));

        assertEquals(thumbnail, service.createThumbnail("alice", 26L).path());
        assertEquals(1, generationCount.get());
        assertTrue(Files.getLastModifiedTime(thumbnail).toInstant().isAfter(Instant.now().minusSeconds(60)));
        assertEquals(0, service.deleteExpiredThumbnails(Instant.now().minusSeconds(86400)));
    }

    @Test
    void createThumbnailCaches192PixelImageThumbnailWithFfmpeg(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440005.png";
        Path imagePath = tempDir.resolve(key);
        Files.writeString(imagePath, "image");
        AtomicInteger generationCount = new AtomicInteger();
        byte[] thumbnailBytes = { 1, 2, 3 };
        FileService service = new FileService(fileRepository, userRepository, config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                assertEquals(imagePath.toRealPath(), source);
                Files.write(destination, thumbnailBytes);
                generationCount.incrementAndGet();
            }
        };

        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 25L))
                .thenReturn(List.of(new DownloadEntry("photo.png", key, "image/png", false)));

        try (FileService.Thumbnail first = service.createThumbnail("alice", 25L);
             FileService.Thumbnail second = service.createThumbnail("alice", 25L)) {
            assertNotNull(first);
            assertNotNull(second);
            assertFalse(first.temporary());
            assertFalse(second.temporary());
            assertEquals(tempDir.resolve(".thumbnails/25.jpg"), first.path());
            assertEquals(first.path(), second.path());
            assertArrayEquals(thumbnailBytes, Files.readAllBytes(first.path()));
            assertEquals(1, generationCount.get());
        }
    }

    @Test
    void createVideoThumbnailUsesExpiredCacheUntilCleanupRemovesIt(@TempDir Path tempDir) throws Exception {
        String key = "550e8400-e29b-41d4-a716-446655440004.mp4";
        Path videoPath = Files.writeString(tempDir.resolve(key), "video");
        AtomicInteger generationCount = new AtomicInteger();
        FileService service = new FileService(fileRepository, userRepository, config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                assertEquals(videoPath.toRealPath(), source);
                Files.write(destination, new byte[] { (byte) generationCount.incrementAndGet() });
            }
        };
        when(config.getStoragePath()).thenReturn(tempDir);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getDownloadTree(42L, 24L)).thenReturn(List.of(new DownloadEntry("clip.mp4", key, "video/mp4", false)));

        Path thumbnail = service.createThumbnail("alice", 24L).path();
        assertArrayEquals(new byte[] { 1 }, Files.readAllBytes(thumbnail));
        Files.setLastModifiedTime(thumbnail, FileTime.from(Instant.now().minusSeconds(172800)));

        Path cachedThumbnail = service.createThumbnail("alice", 24L).path();

        assertEquals(thumbnail, cachedThumbnail);
        assertArrayEquals(new byte[] { 1 }, Files.readAllBytes(cachedThumbnail));
        assertEquals(1, generationCount.get());

        assertTrue(Files.getLastModifiedTime(cachedThumbnail).toInstant().isAfter(Instant.now().minusSeconds(60)));
        assertEquals(0, service.deleteExpiredThumbnails(Instant.now().minusSeconds(86400)));

        Files.setLastModifiedTime(cachedThumbnail, FileTime.from(Instant.now().minusSeconds(172800)));
        assertEquals(1, service.deleteExpiredThumbnails(Instant.now().minusSeconds(86400)));
        assertFalse(Files.exists(thumbnail));

        Path regeneratedThumbnail = service.createThumbnail("alice", 24L).path();
        assertEquals(thumbnail, regeneratedThumbnail);
        assertArrayEquals(new byte[] { 2 }, Files.readAllBytes(regeneratedThumbnail));
        assertEquals(2, generationCount.get());
    }

    @Test
    void deleteStaleUploadArtifactsDeletesOnlyEligibleOldFiles(@TempDir Path tempDir) throws Exception {
        Instant now = Instant.parse("2026-02-01T00:00:00Z");
        Instant old = now.minusSeconds(7200);
        String referencedKey = UUID.randomUUID().toString() + ".txt";

        Path temporary = Files.write(tempDir.resolve(".upload-test.tmp"), new byte[] { 1 });
        Path orphan = Files.write(tempDir.resolve(UUID.randomUUID() + ".bin"), new byte[] { 2 });
        Path referenced = Files.write(tempDir.resolve(referencedKey), new byte[] { 3 });
        Path currentOrphan = Files.write(tempDir.resolve(UUID.randomUUID() + ".bin"), new byte[] { 4 });

        Files.setLastModifiedTime(temporary, FileTime.from(old));
        Files.setLastModifiedTime(orphan, FileTime.from(old));
        Files.setLastModifiedTime(referenced, FileTime.from(old));
        when(config.getStoragePath()).thenReturn(tempDir);
        when(fileRepository.getStoredFileKeys()).thenReturn(Set.of(referencedKey));

        assertEquals(2, fileService.deleteStaleUploadArtifacts(now.minusSeconds(3600)));
        assertFalse(Files.exists(temporary));
        assertFalse(Files.exists(orphan));
        assertTrue(Files.exists(referenced));
        assertTrue(Files.exists(currentOrphan));
    }

    @Test
    void deleteExpiredThumbnailsDeletesOnlyMatchingOldCacheFiles(@TempDir Path tempDir) throws Exception {
        Instant now = Instant.parse("2026-02-01T00:00:00Z");
        Instant old = now.minusSeconds(7200);
        Path thumbnailDirectory = Files.createDirectory(tempDir.resolve(".thumbnails"));
        Path staleThumbnail = Files.write(thumbnailDirectory.resolve("22.jpg"), new byte[] { 1 });
        Path currentThumbnail = Files.write(thumbnailDirectory.resolve("23.jpg"), new byte[] { 2 });
        Path unrelatedFile = Files.write(thumbnailDirectory.resolve("not-a-thumbnail.jpg"), new byte[] { 3 });
        Files.setLastModifiedTime(staleThumbnail, FileTime.from(old));
        Files.setLastModifiedTime(unrelatedFile, FileTime.from(old));
        when(config.getStoragePath()).thenReturn(tempDir);

        assertEquals(1, fileService.deleteExpiredThumbnails(now.minusSeconds(3600)));

        assertFalse(Files.exists(staleThumbnail));
        assertTrue(Files.exists(currentThumbnail));
        assertTrue(Files.exists(unrelatedFile));
    }

    @Test
    void getTrashAddsDeletionAndExpiryDates() throws Exception {
        OffsetDateTime modified = OffsetDateTime.parse("2026-01-02T03:04:05Z");
        OffsetDateTime trashed = OffsetDateTime.parse("2026-02-01T00:00:00Z");
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.getTrash(42L)).thenReturn(List.of(
                new FileRepository.TrashedItem(new File(11, "notes.txt", 12, "not a mime", false, modified), trashed)));

        List<Map<String, Object>> trash = fileService.getTrash("alice");

        assertEquals(1, trash.size());
        assertEquals("11", trash.get(0).get("id"));
        assertEquals("application/octet-stream", trash.get(0).get("mimeType"));
        assertEquals("2026-02-01T00:00Z", trash.get(0).get("trashedAt"));
        assertEquals("2026-03-03T00:00Z", trash.get(0).get("expiresAt"));
    }

    @Test
    void deleteFromTrashRemovesStoredFileAndThumbnail(@TempDir Path storage) throws Exception {
        String storageKey = UUID.randomUUID() + ".txt";
        Path storedFile = Files.writeString(storage.resolve(storageKey), "data");
        Path thumbnail = Files.createDirectories(storage.resolve(".thumbnails")).resolve("11.jpg");
        Files.writeString(thumbnail, "jpg");
        Path unrelated = Files.writeString(storage.resolve("keep.txt"), "keep");
        when(config.getStoragePath()).thenReturn(storage);
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.purgeTrash(42L, 9L, null)).thenReturn(new FileRepository.PurgeResult(1, List.of(
                new FileRepository.PurgedFile(11, storageKey),
                new FileRepository.PurgedFile(12, "../keep.txt"))));

        assertTrue(fileService.deleteFromTrash("alice", 9L));

        assertFalse(Files.exists(storedFile));
        assertFalse(Files.exists(thumbnail));
        assertTrue(Files.exists(unrelated));
    }

    @Test
    void deleteFromTrashReturnsFalseWhenNothingWasPurged() throws Exception {
        when(userRepository.getUserIdByUsername("alice")).thenReturn(42L);
        when(fileRepository.purgeTrash(42L, 9L, null)).thenReturn(new FileRepository.PurgeResult(0, List.of()));

        assertFalse(fileService.deleteFromTrash("alice", 9L));
    }

    @Test
    void purgeExpiredTrashPurgesEachUserBeforeRetentionCutoff(@TempDir Path storage) throws Exception {
        when(config.getStoragePath()).thenReturn(storage);
        when(fileRepository.getUserIdsWithTrashBefore(any())).thenReturn(List.of(1L, 2L));
        when(fileRepository.purgeTrash(eq(1L), isNull(), any())).thenReturn(new FileRepository.PurgeResult(2, List.of()));
        when(fileRepository.purgeTrash(eq(2L), isNull(), any())).thenReturn(new FileRepository.PurgeResult(1, List.of()));
        Instant before = Instant.now().minus(FileService.TRASH_RETENTION);

        assertEquals(3, fileService.purgeExpiredTrash());

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(fileRepository).getUserIdsWithTrashBefore(cutoff.capture());
        assertFalse(cutoff.getValue().isBefore(before));
        assertTrue(cutoff.getValue().isBefore(Instant.now().minus(FileService.TRASH_RETENTION).plusSeconds(1)));
    }

    @Test
    void restoredNamesKeepExtensionAndFitLimit() {
        assertEquals("report.pdf", FileRepository.getRestoredName("report.pdf", false, 0));
        assertEquals("report (1).pdf", FileRepository.getRestoredName("report.pdf", false, 1));
        assertEquals("archive.tar (2).gz", FileRepository.getRestoredName("archive.tar.gz", false, 2));
        assertEquals("photos.2024 (1)", FileRepository.getRestoredName("photos.2024", true, 1));
        assertEquals(".env (1)", FileRepository.getRestoredName(".env", false, 1));
        String longName = "a".repeat(255);
        String restored = FileRepository.getRestoredName(longName, true, 12);
        assertEquals(255, restored.length());
        assertTrue(restored.endsWith(" (12)"));
    }

    // Minimal JPEG: SOI, APP1 Exif segment (big-endian TIFF with IFD0 -> Exif SubIFD holding
    // DateTimeOriginal and OffsetTimeOriginal), EOI
    private static byte[] jpegWithExifDateOriginal(String dateTime, String offset) {
        byte[] date = (dateTime + "\0").getBytes(StandardCharsets.US_ASCII);
        byte[] zone = (offset + "\0").getBytes(StandardCharsets.US_ASCII);
        int subIfdOffset = 8 + 2 + 12 + 4;
        int dateOffset = subIfdOffset + 2 + 2 * 12 + 4;
        int zoneOffset = dateOffset + date.length;

        java.nio.ByteBuffer tiff = java.nio.ByteBuffer.allocate(zoneOffset + zone.length);
        tiff.put(new byte[] { 'M', 'M', 0, 42 }).putInt(8);
        tiff.putShort((short) 1).putShort((short) 0x8769).putShort((short) 4).putInt(1).putInt(subIfdOffset).putInt(0);
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x9003).putShort((short) 2).putInt(date.length).putInt(dateOffset);
        tiff.putShort((short) 0x9011).putShort((short) 2).putInt(zone.length).putInt(zoneOffset);
        tiff.putInt(0).put(date).put(zone);

        byte[] exifHeader = { 'E', 'x', 'i', 'f', 0, 0 };
        int segmentLength = 2 + exifHeader.length + tiff.capacity();
        java.nio.ByteBuffer jpeg = java.nio.ByteBuffer.allocate(2 + 2 + segmentLength + 2);
        jpeg.put((byte) 0xFF).put((byte) 0xD8);
        jpeg.put((byte) 0xFF).put((byte) 0xE1).putShort((short) segmentLength).put(exifHeader).put(tiff.array());
        jpeg.put((byte) 0xFF).put((byte) 0xD9);
        return jpeg.array();
    }

}
