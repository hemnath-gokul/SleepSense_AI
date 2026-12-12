package com.sleepsense.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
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
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
    void deleteRemovesOwnRecording() {
        FileDocument file = new FileDocument();
        file.setId(fileId);
        user.setFiles(new ArrayList<>(List.of(fileId)));
        when(files.findById(fileId)).thenReturn(Optional.of(file));

        service.delete(new DeleteFileRequest(userId.toHexString(), fileId.toHexString()));

        verify(files).delete(file);
        assertEquals(List.of(), user.getFiles());
    }

    @Test
    void deleteRejectsAnotherUsersRecording() {
        when(files.findById(fileId)).thenReturn(Optional.of(new FileDocument()));

        ApiException error = assertThrows(ApiException.class, () -> service.delete(
                new DeleteFileRequest(userId.toHexString(), fileId.toHexString())));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        verify(files, never()).delete(any());
        verify(users, never()).save(any());
    }

    @Test
    void createStoresPredictionsAndAcceptsThePublicUrl() throws Exception {
        Files.write(uploads.resolve("123.npy"), new byte[]{1});

        var response = service.create(new CreateFileRequest(
                userId.toHexString(), "/uploads/123.npy", "Report", "3.2", List.of(0, 2, 4)));

        assertEquals(List.of(0, 2, 4), response.file().predictions());
        assertEquals(List.of(fileId), user.getFiles());
    }

    @Test
    void createRejectsPublicUrlTraversal() throws Exception {
        Files.write(uploads.resolve("123.npy"), new byte[]{1});

        ApiException error = assertThrows(ApiException.class, () -> service.create(new CreateFileRequest(
                userId.toHexString(), "/uploads/../../secret.npy", "Report", null, null)));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
    }

    @Test
    void createRejectsInvalidStages() {
        for (List<Integer> invalid : List.of(List.of(5), List.of(-1), Arrays.asList(1, null))) {
            ApiException error = assertThrows(ApiException.class, () -> service.create(new CreateFileRequest(
                    userId.toHexString(), "/uploads/123.npy", "Report", null, invalid)));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        }
    }
}
