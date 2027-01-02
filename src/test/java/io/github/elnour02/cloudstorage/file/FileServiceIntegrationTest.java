package io.github.elnour02.cloudstorage.file;

import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.execute;
import static io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase.queryLong;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.elnour02.cloudstorage.config.Config;
import io.github.elnour02.cloudstorage.testsupport.DatabaseIntegrationTest;
import io.github.elnour02.cloudstorage.testsupport.PostgresTestDatabase;
import io.github.elnour02.cloudstorage.user.UserRepository;

// Runs the real FileService, FileRepository and UserRepository against PostgreSQL (see DatabaseIntegrationTest) and
// a temporary storage folder. Each test starts with an empty database and one user, alice
class FileServiceIntegrationTest extends DatabaseIntegrationTest {

    static final String USER = "alice";

    @TempDir
    Path storage;

    Config config;
    FileRepository fileRepository;
    FileService fileService;
    long userId;
    long rootId;

    @BeforeEach
    void setUp() throws Exception {
        config = mock(Config.class);
        when(config.getStoragePath()).thenReturn(storage);
        when(config.getMaxUploadFileSize()).thenReturn(10_000_000L);
        when(config.getTrashRetentionDays()).thenReturn(7);

        fileRepository = new FileRepository(database);
        fileService = new FileService(fileRepository, new UserRepository(database), config);
        userId = PostgresTestDatabase.createUser(USER);
        rootId = fileRepository.getRootFolderId(userId);
    }

    // Uploads, folders, renames, folder paths, downloads and stale upload cleanup

    @Test
    void uploadCreatesTheFoldersInItsPathAndStoresTheFile() throws Exception {
        assertUploaded(upload("Photos/2026/beach.txt", "sand"));

        long photos = idOf("Photos");
        long year = idOf("2026");
        long beach = idOf("beach.txt");
        assertEquals(rootId, parentOf(photos));
        assertEquals(photos, parentOf(year));
        assertEquals(year, parentOf(beach));
        assertEquals("sand", Files.readString(storedFile(beach)));
    }

    @Test
    void uploadIntoAnExistingFolderReusesIt() throws Exception {
        assertUploaded(upload("Docs/a.txt", "a"));
        assertUploaded(upload("Docs/b.txt", "b"));

        assertEquals(1, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND name = 'Docs'", userId));
        assertEquals(List.of("a.txt", "b.txt"), namesIn(idOf("Docs")).stream().sorted().toList());
    }

    @Test
    void uploadAddsItsSizeToEveryAncestorFolder() throws Exception {
        assertUploaded(upload("A/B/one.txt", "12345"));
        assertUploaded(upload("A/two.txt", "123"));

        assertEquals(5, sizeOf(idOf("B")));
        assertEquals(8, sizeOf(idOf("A")));
        assertEquals(8, sizeOf(rootId));
    }

    @Test
    void uploadOfAnExistingNameIsRefusedAndLeavesNoStoredFile() throws Exception {
        assertUploaded(upload("same.txt", "first"));

        assertEquals(FileService.UploadResult.ALREADY_EXISTS, upload("same.txt", "second"));
        assertEquals(1, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND name = 'same.txt'", userId));
        try (var stored = Files.list(storage)) {
            assertEquals(1, stored.filter(Files::isRegularFile).count());
        }
        assertEquals(5, sizeOf(rootId));
    }

    @Test
    void uploadCreatesAFolderInItsPathNextToAFileOfTheSameName() throws Exception {
        assertUploaded(upload("Docs", "a file named Docs"));
        assertUploaded(upload("Docs/a.txt", "a"));

        long docsFolder = queryLong("SELECT id FROM files WHERE parent_id = ? AND name = 'Docs' AND is_directory", rootId);
        assertEquals(docsFolder, parentOf(idOf("a.txt")));
        assertEquals(List.of("Docs", "Docs"), namesIn(rootId));
    }

    @Test
    void uploadOfAFileNamedLikeAFolderIsAllowed() throws Exception {
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "notes"));

        assertUploaded(upload("notes", "text"));
        assertEquals(List.of("notes", "notes"), namesIn(rootId));
    }

    @Test
    void uploadIntoATrashedFolderIsRefused() throws Exception {
        assertUploaded(upload("Old/a.txt", "a"));
        long old = idOf("Old");
        assertTrue(fileService.trashItem(USER, old));

        assertEquals(FileService.UploadResult.PARENT_NOT_FOUND, upload(old, "b.txt", "b"));
    }

    @Test
    void createFolderRefusesADuplicateNameButAllowsItInAnotherFolder() throws Exception {
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "Work"));
        assertEquals(FileService.FolderCreationResult.ALREADY_EXISTS, fileService.createFolder(USER, rootId, "Work"));

        long work = idOf("Work");
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, work, "Inner"));
        assertEquals(List.of("Inner"), namesIn(work));
    }

    @Test
    void createFolderAllowsTheNameOfAFileInTheSameFolder() throws Exception {
        assertUploaded(upload("notes", "text"));

        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "notes"));
        assertEquals(2, queryLong("SELECT COUNT(*) FROM files WHERE parent_id = ? AND name = 'notes'", rootId));
    }

    @Test
    void createFolderInAMissingOrTrashedFolderIsRefused() throws Exception {
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "Old"));
        long old = idOf("Old");
        assertTrue(fileService.trashItem(USER, old));

        assertEquals(FileService.FolderCreationResult.PARENT_NOT_FOUND, fileService.createFolder(USER, old, "Inner"));
        assertEquals(0, queryLong("SELECT COUNT(*) FROM files WHERE name = 'Inner'"));
    }

    @Test
    void usersCannotUseEachOthersFolders() throws Exception {
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "Private"));
        long privateFolder = idOf("Private");
        PostgresTestDatabase.createUser("bob");

        assertEquals(FileService.FolderCreationResult.PARENT_NOT_FOUND, fileService.createFolder("bob", privateFolder, "Sneaky"));
        assertNull(fileService.getFolderContents("bob", privateFolder));
        assertEquals(FileService.RenameResult.FILE_NOT_FOUND, fileService.renameItem("bob", privateFolder, "Mine"));
        assertFalse(fileService.trashItem("bob", privateFolder));
    }

    @Test
    void renameKeepsTheExtensionAndAllowsDotsInTheNewName() throws Exception {
        assertUploaded(upload(".config.json", "{}"));
        long config = idOf(".config.json");

        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem(USER, config, ".settings"));
        assertEquals(".settings.json", PostgresTestDatabase.queryString("SELECT name FROM files WHERE id = ?", config));

        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem(USER, config, "photo.png"));
        assertEquals("photo.png.json", PostgresTestDatabase.queryString("SELECT name FROM files WHERE id = ?", config));
    }

    @Test
    void renameDoesNotLetAFileWithoutExtensionGainOne() throws Exception {
        assertUploaded(upload("README", "read me"));
        long readme = idOf("README");

        assertEquals(FileService.RenameResult.INVALID_NAME, fileService.renameItem(USER, readme, "readme.md"));
        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem(USER, readme, "NOTES"));
        assertEquals("NOTES", PostgresTestDatabase.queryString("SELECT name FROM files WHERE id = ?", readme));
    }

    @Test
    void renameToAnExistingNameIsRefused() throws Exception {
        assertUploaded(upload("a.txt", "a"));
        assertUploaded(upload("b.txt", "b"));

        assertEquals(FileService.RenameResult.ALREADY_EXISTS, fileService.renameItem(USER, idOf("b.txt"), "a"));
    }

    @Test
    void parentFolderPathListsTheAncestorsBelowTheRootFromTheTopDown() throws Exception {
        assertUploaded(upload("A/B/C/file.txt", "x"));

        List<String> path = fileService.getParentFolderPath(USER, idOf("C")).stream()
                .map(segment -> (String) segment.get("name"))
                .toList();
        // The root folder is left out: the breadcrumb shows it on its own
        assertEquals(List.of("A", "B"), path);
    }

    @Test
    void parentFolderPathOfATrashedFolderIsNotFound() throws Exception {
        assertUploaded(upload("A/B/file.txt", "x"));
        long b = idOf("B");
        assertTrue(fileService.trashItem(USER, idOf("A")));

        assertNull(fileService.getParentFolderPath(USER, b));
    }

    @Test
    void folderDownloadContainsEveryLiveFileButNoTrashedOnes() throws Exception {
        assertUploaded(upload("Album/one.txt", "1"));
        assertUploaded(upload("Album/Sub/two.txt", "2"));
        assertUploaded(upload("Album/gone.txt", "3"));
        assertTrue(fileService.trashItem(USER, idOf("gone.txt")));

        var download = (FileService.FolderDownload) fileService.createDownload(USER, idOf("Album"));
        List<String> names = download.entries().stream().map(FileService.ArchiveEntry::name).sorted().toList();
        assertEquals(List.of("Album/", "Album/Sub/", "Album/Sub/two.txt", "Album/one.txt"), names);
        assertNull(fileService.createDownload(USER, idOf("gone.txt")));
    }

    @Test
    void singleFileDownloadAndPreviewServeTheStoredFileToItsOwnerOnly() throws Exception {
        assertUploaded(upload("Docs/notes.txt", "hello"));
        long notes = idOf("notes.txt");

        var download = (FileService.Download) fileService.createDownload(USER, notes);
        assertEquals("notes.txt", download.fileName());
        assertEquals("hello", Files.readString(download.path()));

        FileService.Download preview = fileService.createPreview(USER, notes);
        assertEquals("text/plain", preview.contentType());
        assertEquals("hello", Files.readString(preview.path()));
        assertNull(fileService.createPreview(USER, idOf("Docs")));

        PostgresTestDatabase.createUser("bob");
        assertNull(fileService.createDownload("bob", notes));
        assertNull(fileService.createPreview("bob", notes));

        assertTrue(fileService.trashItem(USER, notes));
        assertNull(fileService.createPreview(USER, notes));
    }

    @Test
    void folderContentsListFoldersFirstThenFilesByName() throws Exception {
        assertUploaded(upload("cherry.txt", "c"));
        assertUploaded(upload("apple.txt", "a"));
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "date"));
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "banana"));

        assertEquals(List.of("banana", "date", "apple.txt", "cherry.txt"), namesIn(rootId));
    }

    // Modified dates

    @Test
    void uploadKeepsTheModifiedDateTheClientSent() throws Exception {
        Instant sent = Instant.parse("2024-03-01T12:34:56Z");
        byte[] bytes = "old".getBytes(StandardCharsets.UTF_8);
        assertUploaded(fileService.uploadFile(USER, null, "old.txt", new ByteArrayInputStream(bytes), bytes.length, "text/plain", sent));

        long old = idOf("old.txt");
        assertEquals(sent.getEpochSecond(), queryLong("SELECT EXTRACT(EPOCH FROM modified_at)::bigint FROM files WHERE id = ?", old));
        Map<String, Object> listed = fileService.getFolderContents(USER, rootId).get(0);
        assertEquals(sent, OffsetDateTime.parse((String) listed.get("modifiedAt")).toInstant());
        // The folder it went into changed now, whatever the file's own date
        assertEquals(1, queryLong("SELECT COUNT(*) FROM files WHERE id = ? AND modified_at > CURRENT_TIMESTAMP - INTERVAL '1 minute'", rootId));
    }

    @Test
    void uploadAndNewFolderMoveEveryAncestorsModifiedDateForward() throws Exception {
        assertUploaded(upload("A/B/old.txt", "x"));
        assertUploaded(upload("Other/x.txt", "x"));

        backdateEverything();
        assertUploaded(upload("A/B/new.txt", "y"));
        for (long folder : List.of(idOf("B"), idOf("A"), rootId))
            assertFalse(isBackdated(folder));
        assertTrue(isBackdated(idOf("Other")));
        assertTrue(isBackdated(idOf("old.txt")));

        backdateEverything();
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, idOf("B"), "C"));
        for (long folder : List.of(idOf("B"), idOf("A"), rootId))
            assertFalse(isBackdated(folder));
        assertTrue(isBackdated(idOf("Other")));
        assertTrue(isBackdated(idOf("old.txt")));
    }

    @Test
    void renamingMovesTheItemsAndEveryAncestorsModifiedDateForward() throws Exception {
        assertUploaded(upload("A/B/file.txt", "x"));
        assertUploaded(upload("A/B/sibling.txt", "x"));
        assertUploaded(upload("Other/x.txt", "x"));
        long file = idOf("file.txt");

        backdateEverything();
        assertEquals(FileService.RenameResult.RENAMED, fileService.renameItem(USER, file, "renamed"));

        for (long changed : List.of(file, idOf("B"), idOf("A"), rootId))
            assertFalse(isBackdated(changed));
        assertTrue(isBackdated(idOf("sibling.txt")));
        assertTrue(isBackdated(idOf("Other")));
    }

    @Test
    void staleUploadCleanupDeletesOnlyFilesWithoutARow() throws Exception {
        assertUploaded(upload("live.txt", "live"));
        assertUploaded(upload("trashed.txt", "trashed"));
        assertTrue(fileService.trashItem(USER, idOf("trashed.txt")));
        Path live = storedFile(idOf("live.txt"));
        Path trashed = storedFile(idOf("trashed.txt"));
        // A stored file whose row was never inserted, as after a crash between the two steps of an upload
        Path orphan = Files.writeString(storage.resolve(UUID.randomUUID() + ".txt"), "orphan");

        // Every file counts as old enough, so only the database decides what is kept
        assertEquals(1, fileService.deleteStaleUploadArtifacts(Instant.now().plusSeconds(60)));

        assertTrue(Files.exists(live));
        assertTrue(Files.exists(trashed));
        assertFalse(Files.exists(orphan));
    }

    @Test
    void staleUploadCleanupLeavesRecentFilesAlone() throws Exception {
        Path orphan = Files.writeString(storage.resolve(UUID.randomUUID() + ".txt"), "maybe an upload in progress");

        assertEquals(0, fileService.deleteStaleUploadArtifacts(Instant.now().minusSeconds(3600)));
        assertTrue(Files.exists(orphan));
    }

    // Trash, restore and permanent deletion

    @Test
    void trashingAFolderListsOnlyTheFolderAndHidesItsContents() throws Exception {
        assertUploaded(upload("Holiday/beach.txt", "sand"));
        assertUploaded(upload("Holiday/Day 2/sea.txt", "water"));

        assertTrue(fileService.trashItem(USER, idOf("Holiday")));

        assertEquals(List.of("Holiday"), trashNames());
        assertEquals(List.of(), namesIn(rootId));
        assertNull(fileService.getFolderContents(USER, idOf("Holiday")));
    }

    @Test
    void trashingShrinksFolderSizesButStillCountsAsStorageUsed() throws Exception {
        assertUploaded(upload("A/B/big.txt", "1234567890"));
        assertUploaded(upload("A/small.txt", "12"));

        assertTrue(fileService.trashItem(USER, idOf("B")));

        assertEquals(2, sizeOf(idOf("A")));
        assertEquals(2, sizeOf(rootId));
        assertEquals(12, storageUsed());
    }

    @Test
    void trashingAnItemTwiceFails() throws Exception {
        assertUploaded(upload("a.txt", "a"));
        long a = idOf("a.txt");

        assertTrue(fileService.trashItem(USER, a));
        assertFalse(fileService.trashItem(USER, a));
    }

    @Test
    void theRootFolderCannotBeTrashed() throws Exception {
        assertFalse(fileService.trashItem(USER, rootId));
    }

    @Test
    void aTrashedNameCanBeReusedByANewUpload() throws Exception {
        assertUploaded(upload("report.txt", "old"));
        assertTrue(fileService.trashItem(USER, idOf("report.txt")));

        assertUploaded(upload("report.txt", "new"));
        assertEquals(2, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND name = 'report.txt'", userId));
    }

    @Test
    void restoringPutsTheItemBackWithItsContentsAndSizes() throws Exception {
        assertUploaded(upload("Docs/Sub/a.txt", "12345"));
        long docs = idOf("Docs");
        assertTrue(fileService.trashItem(USER, idOf("Sub")));

        assertEquals(FileService.RestoreResult.RESTORED, fileService.restoreItem(USER, idOf("Sub")));

        assertEquals(List.of("Sub"), namesIn(docs));
        assertEquals(List.of("a.txt"), namesIn(idOf("Sub")));
        assertEquals(5, sizeOf(docs));
        assertEquals(5, sizeOf(rootId));
        assertEquals(List.of(), trashNames());
        assertEquals(0, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND trashed_at IS NOT NULL", userId));
    }

    @Test
    void restoringAFileWhoseFolderIsTrashedPutsItInTheRoot() throws Exception {
        assertUploaded(upload("Holiday/beach.txt", "sand"));
        long beach = idOf("beach.txt");
        assertTrue(fileService.trashItem(USER, beach));
        assertTrue(fileService.trashItem(USER, idOf("Holiday")));

        assertEquals(FileService.RestoreResult.RESTORED, fileService.restoreItem(USER, beach));

        assertEquals(rootId, parentOf(beach));
        assertEquals(List.of("beach.txt"), namesIn(rootId));
        assertEquals(4, sizeOf(rootId));
        assertEquals(List.of("Holiday"), trashNames());
    }

    @Test
    void restoringOverAnExistingNameAddsANumber() throws Exception {
        assertUploaded(upload("report.pdf", "old"));
        long old = idOf("report.pdf");
        assertTrue(fileService.trashItem(USER, old));
        assertUploaded(upload("report.pdf", "new"));

        assertEquals(FileService.RestoreResult.RESTORED, fileService.restoreItem(USER, old));

        assertEquals("report (1).pdf", PostgresTestDatabase.queryString("SELECT name FROM files WHERE id = ?", old));
        assertEquals(List.of("report (1).pdf", "report.pdf"), namesIn(rootId).stream().sorted().toList());
    }

    @Test
    void restoringAFolderNextToAFileOfTheSameNameKeepsItsName() throws Exception {
        assertEquals(FileService.FolderCreationResult.CREATED, fileService.createFolder(USER, rootId, "notes"));
        long folder = idOf("notes");
        assertTrue(fileService.trashItem(USER, folder));
        assertUploaded(upload("notes", "text"));

        assertEquals(FileService.RestoreResult.RESTORED, fileService.restoreItem(USER, folder));

        assertEquals("notes", PostgresTestDatabase.queryString("SELECT name FROM files WHERE id = ?", folder));
        assertEquals(List.of("notes", "notes"), namesIn(rootId));
    }

    @Test
    void restoredNamesKeepTheExtensionAndFitTheNameLimit() throws Exception {
        assertEquals("report.pdf", numberedName("report.pdf", false, 0));
        assertEquals("report (1).pdf", numberedName("report.pdf", false, 1));
        assertEquals("archive.tar (2).gz", numberedName("archive.tar.gz", false, 2));
        assertEquals("photos.2024 (1)", numberedName("photos.2024", true, 1));
        assertEquals(".env (1)", numberedName(".env", false, 1));
        assertEquals("draft. (1)", numberedName("draft.", false, 1));

        String restored = numberedName("a".repeat(255), true, 12);
        assertEquals(255, restored.length());
        assertTrue(restored.endsWith(" (12)"));
        
        String restoredFile = numberedName("a".repeat(251) + ".txt", false, 3);
        assertEquals(255, restoredFile.length());
        assertTrue(restoredFile.endsWith(" (3).txt"));
    }

    @Test
    void restoringSomethingNotInTheTrashIsNotFound() throws Exception {
        assertUploaded(upload("Docs/a.txt", "a"));
        long a = idOf("a.txt");

        assertEquals(FileService.RestoreResult.NOT_FOUND, fileService.restoreItem(USER, a));
        // Inside a trashed folder, but not trashed on its own: only the folder can be restored
        assertTrue(fileService.trashItem(USER, idOf("Docs")));
        assertEquals(FileService.RestoreResult.NOT_FOUND, fileService.restoreItem(USER, a));
    }

    @Test
    void deletingAFolderPermanentlyRemovesItsRowsAndStoredFiles() throws Exception {
        assertUploaded(upload("Old/a.txt", "a"));
        assertUploaded(upload("Old/Sub/b.txt", "bb"));
        Path a = storedFile(idOf("a.txt"));
        Path b = storedFile(idOf("b.txt"));
        long old = idOf("Old");
        assertTrue(fileService.trashItem(USER, old));

        assertTrue(fileService.deleteFromTrash(USER, old));

        assertEquals(0, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND parent_id IS NOT NULL", userId));
        assertFalse(Files.exists(a));
        assertFalse(Files.exists(b));
        assertEquals(0, storageUsed());
        assertEquals(List.of(), trashNames());
    }

    @Test
    void deletingAFolderPermanentlyKeepsItemsThatWereTrashedOnTheirOwn() throws Exception {
        assertUploaded(upload("Holiday/beach.txt", "sand"));
        assertUploaded(upload("Holiday/sea.txt", "water"));
        long beach = idOf("beach.txt");
        Path beachFile = storedFile(beach);
        Path seaFile = storedFile(idOf("sea.txt"));
        long holiday = idOf("Holiday");
        assertTrue(fileService.trashItem(USER, beach));
        assertTrue(fileService.trashItem(USER, holiday));

        assertTrue(fileService.deleteFromTrash(USER, holiday));

        assertEquals(List.of("beach.txt"), trashNames());
        assertEquals(rootId, parentOf(beach));
        assertTrue(Files.exists(beachFile));
        assertFalse(Files.exists(seaFile));
        assertEquals(4, storageUsed());

        assertEquals(FileService.RestoreResult.RESTORED, fileService.restoreItem(USER, beach));
        assertEquals(List.of("beach.txt"), namesIn(rootId));
    }

    @Test
    void deletingSomethingNotInTheTrashDoesNothing() throws Exception {
        assertUploaded(upload("keep.txt", "keep"));
        long keep = idOf("keep.txt");

        assertFalse(fileService.deleteFromTrash(USER, keep));
        assertEquals(List.of("keep.txt"), namesIn(rootId));
        assertTrue(Files.exists(storedFile(keep)));
    }

    @Test
    void anotherUserCannotTouchTheTrash() throws Exception {
        assertUploaded(upload("secret.txt", "s"));
        long secret = idOf("secret.txt");
        assertTrue(fileService.trashItem(USER, secret));
        PostgresTestDatabase.createUser("bob");

        assertEquals(List.of(), fileService.getTrash("bob"));
        assertEquals(FileService.RestoreResult.NOT_FOUND, fileService.restoreItem("bob", secret));
        assertFalse(fileService.deleteFromTrash("bob", secret));
        assertEquals(0, fileService.emptyTrash("bob"));
        assertEquals(List.of("secret.txt"), trashNames());
    }

    @Test
    void emptyingTheTrashDeletesEveryEntryAndLeavesLiveFilesAlone() throws Exception {
        assertUploaded(upload("Old/a.txt", "a"));
        assertUploaded(upload("b.txt", "bb"));
        assertUploaded(upload("keep.txt", "keep"));
        Path a = storedFile(idOf("a.txt"));
        Path b = storedFile(idOf("b.txt"));
        assertTrue(fileService.trashItem(USER, idOf("a.txt")));
        assertTrue(fileService.trashItem(USER, idOf("Old")));
        assertTrue(fileService.trashItem(USER, idOf("b.txt")));

        assertEquals(3, fileService.emptyTrash(USER));

        assertEquals(List.of(), trashNames());
        assertEquals(List.of("keep.txt"), namesIn(rootId));
        assertFalse(Files.exists(a));
        assertFalse(Files.exists(b));
        assertEquals(4, storageUsed());
    }

    @Test
    void trashListsTheMostRecentlyTrashedFirstWithItsExpiryDate() throws Exception {
        assertUploaded(upload("first.txt", "1"));
        assertUploaded(upload("second.txt", "2"));
        assertTrue(fileService.trashItem(USER, idOf("first.txt")));
        assertTrue(fileService.trashItem(USER, idOf("second.txt")));

        assertEquals(List.of("second.txt", "first.txt"), trashNames());
        for (Map<String, Object> item : fileService.getTrash(USER)) {
            OffsetDateTime trashedAt = OffsetDateTime.parse((String) item.get("trashedAt"));
            assertEquals(trashedAt.plusDays(7).toInstant(), OffsetDateTime.parse((String) item.get("expiresAt")).toInstant());
        }
    }

    @Test
    void onlyTheUsersOwnTrashedFilesHaveTrashThumbnails() throws Exception {
        FileService service = serviceWithFakeThumbnails();
        assertUploaded(upload("trashed.mp4", "video"));
        assertUploaded(upload("live.mp4", "video"));
        assertUploaded(upload("Clips/clip.mp4", "video"));
        // The content is not a real video, so set the type the upload would have detected for one
        execute("UPDATE files SET mime_type = 'video/mp4' WHERE owner_id = ? AND is_directory = FALSE", userId);
        long trashed = idOf("trashed.mp4");
        long live = idOf("live.mp4");
        long clips = idOf("Clips");
        assertTrue(service.trashItem(USER, trashed));
        assertTrue(service.trashItem(USER, clips));

        assertNotNull(service.createTrashThumbnail(USER, trashed));
        assertNull(service.createTrashThumbnail(USER, live));
        assertNull(service.createTrashThumbnail(USER, clips));
        PostgresTestDatabase.createUser("bob");
        assertNull(service.createTrashThumbnail("bob", trashed));

        // The live route is the other way round
        assertNotNull(service.createThumbnail(USER, live));
        assertNull(service.createThumbnail(USER, trashed));
    }

    @Test
    void theDailyPurgeDeletesOnlyEntriesOlderThanThirtyDays() throws Exception {
        assertUploaded(upload("Expired/a.txt", "a"));
        assertUploaded(upload("recent.txt", "recent"));
        long expired = idOf("Expired");
        assertTrue(fileService.trashItem(USER, expired));
        assertTrue(fileService.trashItem(USER, idOf("recent.txt")));
        // Backdate the folder and everything trashed with it
        execute("UPDATE files SET trashed_at = trashed_at - INTERVAL '31 days' WHERE trash_root_id = ?", expired);

        assertEquals(1, fileService.purgeExpiredTrash());

        assertEquals(List.of("recent.txt"), trashNames());
        assertEquals(0, queryLong("SELECT COUNT(*) FROM files WHERE owner_id = ? AND name IN ('Expired', 'a.txt')", userId));
    }

    // Uploads text content to a path relative to the root folder (folders in the path are created)
    FileService.UploadResult upload(String relativePath, String content) throws Exception {
        return upload(null, relativePath, content);
    }

    FileService.UploadResult upload(Long folderId, String relativePath, String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return fileService.uploadFile(USER, folderId, relativePath, new ByteArrayInputStream(bytes), bytes.length, "text/plain", null);
    }

    // The id of the user's only item with this name; tests use unique names to keep this unambiguous
    long idOf(String name) throws Exception {
        Long id = queryLong("SELECT id FROM files WHERE owner_id = ? AND name = ?", userId, name);
        if (id == null)
            throw new AssertionError("No item named " + name);
        return id;
    }

    long sizeOf(long fileId) throws Exception {
        return queryLong("SELECT size FROM files WHERE id = ?", fileId);
    }

    long parentOf(long fileId) throws Exception {
        return queryLong("SELECT parent_id FROM files WHERE id = ?", fileId);
    }

    Path storedFile(long fileId) throws Exception {
        return storage.resolve(PostgresTestDatabase.queryString("SELECT storage_key FROM files WHERE id = ?", fileId));
    }

    // Storage used by the user: every file they own, including the ones in the trash
    long storageUsed() throws Exception {
        return queryLong("SELECT COALESCE(SUM(size), 0) FROM files WHERE owner_id = ? AND is_directory = FALSE", userId);
    }

    List<String> namesIn(long folderId) throws Exception {
        return fileService.getFolderContents(USER, folderId).stream().map(item -> (String) item.get("name")).toList();
    }

    List<String> trashNames() throws Exception {
        return fileService.getTrash(USER).stream().map(item -> (String) item.get("name")).toList();
    }

    // Sets every item of the user to an old modified date, so a test can see which ones a change moves forward
    void backdateEverything() throws Exception {
        execute("UPDATE files SET modified_at = TIMESTAMPTZ '2000-01-01 00:00:00+00' WHERE owner_id = ?", userId);
    }

    boolean isBackdated(long fileId) throws Exception {
        return queryLong("SELECT COUNT(*) FROM files WHERE id = ? AND modified_at = TIMESTAMPTZ '2000-01-01 00:00:00+00'",
                fileId) == 1;
    }

    // A FileService whose thumbnails are written by the test instead of ffmpeg, so no ffmpeg install is needed
    FileService serviceWithFakeThumbnails() {
        return new FileService(fileRepository, new UserRepository(database), config) {
            @Override
            void generateVideoThumbnail(Path source, Path destination) throws IOException {
                Files.write(destination, new byte[] { 1 });
            }
        };
    }

    static void assertUploaded(FileService.UploadResult result) {
        assertEquals(FileService.UploadResult.UPLOADED, result);
    }

    static String numberedName(String name, boolean directory, int number) throws Exception {
        return PostgresTestDatabase.queryString("SELECT numbered_name(?, ?, ?)", name, directory, number);
    }

}
