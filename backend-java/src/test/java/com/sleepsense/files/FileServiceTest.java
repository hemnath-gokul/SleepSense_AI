package com.sleepsense.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.dto.CreateFileRequest;
import com.sleepsense.files.dto.DeleteFileRequest;
import com.sleepsense.support.SampleRecording;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class FileServiceTest {

    @TempDir
    Path uploads;

    private final ObjectId userId = new ObjectId();
    private final ObjectId fileId = new ObjectId();
    private FileRepository files;
    private UserRepository users;
    private UserDocument user;
    private FileService service;

    @BeforeEach
    void setUp() {
        files = mock(FileRepository.class);
        users = mock(UserRepository.class);
        user = new UserDocument();
        user.setId(userId);
        user.setFiles(new ArrayList<>());
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(files.save(any())).thenAnswer(call -> {
            FileDocument saved = call.getArgument(0);
            saved.setId(fileId);
            return saved;
        });
        AppProperties properties = new AppProperties(
                null, new AppProperties.Uploads(uploads.toString()), null, null);
        service = new FileService(files, users, new UploadService(properties));
    }

    @Test
    void uploadIsPendingAndBelongsToTheCaller() throws Exception {
        String key = service.upload(userId, SampleRecording.npy()).storageKey();

        ArgumentCaptor<FileDocument> saved = ArgumentCaptor.forClass(FileDocument.class);
        verify(files).save(saved.capture());
        assertEquals(userId, saved.getValue().getOwnerId());
        assertEquals(RecordingStatus.PENDING, saved.getValue().getStatus());
        assertEquals(key, saved.getValue().getStorageKey());
        assertTrue(Files.exists(uploads.resolve(key)));
    }

    @Test
    void uploadLeavesNoFileWhenItsOwnerCannotBeRecorded() throws Exception {
        doThrow(new IllegalStateException("database down")).when(files).save(any());

        assertThrows(IllegalStateException.class,
                () -> service.upload(userId, SampleRecording.npy()));

        try (var stored = Files.list(uploads)) {
            assertEquals(0, stored.count());
        }
    }

    @Test
    void createClaimsTheCallersUpload() {
        FileDocument saved = new FileDocument();
        saved.setId(fileId);
        saved.setPath("/server/secret/key.npy");
        saved.setStorageKey("key.npy");
        when(files.claimPendingUpload(eq(userId), eq("key.npy"), eq("Report"), eq("3.2"), eq(List.of(0, 2, 4)), any()))
                .thenReturn(1L);
        when(files.findByOwnerIdAndStorageKeyAndStatus(userId, "key.npy", RecordingStatus.ACTIVE))
                .thenReturn(Optional.of(saved));

        var response = service.create(userId, new CreateFileRequest(
                null, "key.npy", "Report", "3.2", List.of(0, 2, 4)));

        assertEquals("key.npy", response.file().path());
        assertEquals(List.of(fileId), user.getFiles());
    }

    @Test
    void createRejectsAnUploadTheCallerDoesNotOwn() {
        ApiException error = assertThrows(ApiException.class, () -> service.create(userId,
                new CreateFileRequest(null, "someone-elses.npy", "Report", null, null)));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(users, never()).save(any());
    }

    @Test
    void deleteRemovesOnlyTheOwnersActiveRecording() {
        user.setFiles(new ArrayList<>(List.of(fileId)));
        when(files.deleteByIdAndOwnerIdAndStatus(fileId, userId, RecordingStatus.ACTIVE)).thenReturn(1L);

        service.delete(userId, new DeleteFileRequest(null, fileId.toHexString()));

        assertEquals(List.of(), user.getFiles());
    }

    @Test
    void deleteIgnoresTheUsersFileListAsProofOfOwnership() {
        user.setFiles(new ArrayList<>(List.of(fileId)));

        ApiException error = assertThrows(ApiException.class, () -> service.delete(userId,
                new DeleteFileRequest(null, fileId.toHexString())));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(users, never()).save(any());
    }

    @Test
    void createRejectsInvalidStages() {
        for (List<Integer> invalid : List.of(List.of(5), List.of(-1), Arrays.asList(1, null))) {
            ApiException error = assertThrows(ApiException.class, () -> service.create(userId, new CreateFileRequest(
                    null, "123.npy", "Report", null, invalid)));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        }
    }
}
