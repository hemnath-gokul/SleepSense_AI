package com.sleepsense.files;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.support.SampleRecording;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

class UploadServiceTest {

    @TempDir
    Path root;

    private Path uploads;
    private UploadService service;

    @BeforeEach
    void setUp() {
        uploads = root.resolve("uploads");
        service = new UploadService(new AppProperties(
                null, new AppProperties.Uploads(uploads.toString()), null, null));
    }

    @Test
    void opensExactlyWhatWasStored() throws Exception {
        byte[] original = SampleRecording.npy().getBytes();

        StoredFile opened = service.open(service.store(SampleRecording.npy()).storageKey());

        try (var content = opened.content()) {
            assertArrayEquals(original, content.readAllBytes());
        }
        assertEquals(original.length, opened.size());
        assertEquals(".npy", opened.extension());
    }

    @Test
    void neverReplacesAnExistingFile() throws Exception {
        UUID name = UUID.randomUUID();
        String key = service.store(content(1), name).storageKey();

        assertThrows(UncheckedIOException.class, () -> service.store(content(2), name));

        assertArrayEquals(content(1).getBytes(), Files.readAllBytes(uploads.resolve(key)));
    }

    @Test
    void concurrentUploadsWithTheSameNameStaySeparate() throws Exception {
        List<Callable<String>> uploadsToRun = IntStream.range(0, 40)
                .<Callable<String>>mapToObj(index -> () -> service.store(content(index)).storageKey())
                .toList();
        List<String> keys = new ArrayList<>();
        var pool = Executors.newFixedThreadPool(8);
        try {
            for (var stored : pool.invokeAll(uploadsToRun)) {
                keys.add(stored.get());
            }
        } finally {
            pool.shutdown();
        }

        assertEquals(40, new HashSet<>(keys).size());
        for (int index = 0; index < keys.size(); index++) {
            assertArrayEquals(content(index).getBytes(), Files.readAllBytes(uploads.resolve(keys.get(index))));
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "../secret.npy",
            "..\\secret.npy",
            "/etc/passwd",
            "C:\\Windows\\win.ini",
            "secret.npy",
            "00000000-0000-0000-0000-000000000000/../../secret.npy",
            "00000000-0000-0000-0000-000000000000.npy:stream",
            "00000000-0000-0000-0000-000000000000.npy\n"})
    void refusesAnyKeyItDidNotGenerate(String key) throws Exception {
        Files.writeString(root.resolve("secret.npy"), "secret");
        Files.writeString(uploads.resolve("secret.npy"), "secret");

        assertUnavailable(key);
    }

    @Test
    void missingFilesAndDirectoriesAreUnavailable() throws Exception {
        assertUnavailable(UUID.randomUUID() + ".npy");

        String directory = UUID.randomUUID() + ".npy";
        Files.createDirectory(uploads.resolve(directory));
        assertUnavailable(directory);
    }

    @Test
    void refusesLinksEvenWithinTheUploadDirectory() throws Exception {
        Path outside = Files.writeString(root.resolve("secret.npy"), "secret");
        Path inside = uploads.resolve(service.store(SampleRecording.npy()).storageKey());
        for (Path target : List.of(outside, inside)) {
            String key = UUID.randomUUID() + ".npy";
            try {
                Files.createSymbolicLink(uploads.resolve(key), target);
            } catch (IOException | UnsupportedOperationException error) {
                abort("This machine does not allow creating symbolic links");
            }
            assertUnavailable(key);
            assertThrows(IOException.class, () -> service.delete(key));
            assertTrue(Files.exists(target));
        }
    }

    @Test
    void deletingIsRepeatableAndLimitedToStoredFiles() throws Exception {
        String key = service.store(SampleRecording.npy()).storageKey();
        service.delete(key);
        service.delete(key);
        assertFalse(Files.exists(uploads.resolve(key)));

        Path outside = Files.writeString(root.resolve("secret.npy"), "secret");
        String folder = UUID.randomUUID() + ".npy";
        Files.createDirectory(uploads.resolve(folder));
        for (String refused : List.of("../secret.npy", outside.toString(), "", folder)) {
            assertThrows(IOException.class, () -> service.delete(refused), refused);
        }
        assertTrue(Files.exists(outside));
        assertTrue(Files.exists(uploads.resolve(folder)));
    }

    @Test
    void anUnreachableUploadDirectoryIsNotMistakenForADeletedFile() throws Exception {
        Files.delete(uploads);

        assertThrows(IOException.class, () -> service.delete(UUID.randomUUID() + ".npy"));
    }

    @Test
    void simultaneousDeletesOfOneFileAllSucceed() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 1000; round++) {
                String key = UUID.randomUUID() + ".npy";
                Files.writeString(uploads.resolve(key), "synthetic");
                Callable<Void> delete = () -> {
                    service.delete(key);
                    return null;
                };
                for (var result : pool.invokeAll(List.of(delete, delete, delete, delete))) {
                    result.get();
                }
                assertFalse(Files.exists(uploads.resolve(key)));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aFileThatCannotBeDeletedIsStillReported() throws Exception {
        String key = UUID.randomUUID() + ".npy";
        Path file = Files.writeString(uploads.resolve(key), "synthetic");
        Files.setAttribute(file, "dos:readonly", true);
        try {
            assertThrows(AccessDeniedException.class, () -> service.delete(key));
            assertTrue(Files.exists(file));
        } finally {
            Files.setAttribute(file, "dos:readonly", false);
        }
    }

    @Test
    void recognisesOnlyPathsToItsOwnFile() {
        String key = UUID.randomUUID() + ".npy";
        assertTrue(service.isOwnFile(key, uploads.resolve(key).toString()));
        assertTrue(service.isOwnFile(key, null));
        for (String path : List.of(root.resolve(key).toString(), uploads.resolve("../" + key).toString(), key, "\0")) {
            assertFalse(service.isOwnFile(key, path), path);
        }
        assertFalse(service.isOwnFile("../" + key, null));
        assertFalse(service.isOwnFile(null, null));
    }

    private void assertUnavailable(String key) {
        ApiException error = assertThrows(ApiException.class, () -> service.open(key));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatus());
        assertTrue(error.getMessage().equals("Recording file is unavailable"));
    }

    /** Same client file name every time, different bytes. */
    private static MockMultipartFile content(int index) throws IOException {
        byte[] base = SampleRecording.npy().getBytes();
        byte[] data = java.util.Arrays.copyOf(base, base.length + 1);
        data[base.length] = (byte) index;
        return new MockMultipartFile("file", "night.npy", "application/octet-stream", data);
    }
}
