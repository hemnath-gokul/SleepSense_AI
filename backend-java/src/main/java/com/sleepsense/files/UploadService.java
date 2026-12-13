package com.sleepsense.files;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Stores a multipart EEG recording on disk under a random name.
 *
 * <p>Untrusted uploads are validated by {@link EegUploadValidator} before any
 * bytes are written. The extension allowlist and size cap are configuration
 * driven; production removes the legacy {@code .pt} pickle entry.</p>
 */
@Service
public class UploadService {

    private static final Logger log = LoggerFactory.getLogger(UploadService.class);
    /**
     * What {@link #store} generates, or the millisecond names of older uploads,
     * so a key can never contain a path.
     */
    private static final Pattern STORAGE_KEY = Pattern.compile(
            "(?:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|[0-9]{13})(\\.[A-Za-z0-9]{1,10})?");

    private static final int DELETE_ATTEMPTS = 5;
    private static final long DELETE_RETRY_MILLIS = 20;

    private final Path uploadDirectory;
    private final EegUploadValidator validator;

    public UploadService(AppProperties properties) {
        this.uploadDirectory = Paths.get(properties.uploads().dir()).toAbsolutePath().normalize();
        this.validator = new EegUploadValidator(properties);
        try {
            Files.createDirectories(uploadDirectory);
        } catch (IOException error) {
            throw new UncheckedIOException("Could not create upload directory " + uploadDirectory, error);
        }
    }

    public StoredUpload store(MultipartFile file) {
        return store(file, UUID.randomUUID());
    }

    StoredUpload store(MultipartFile file, UUID name) {
        validator.validate(file);

        String filename = name + storedExtension(file.getOriginalFilename());
        Path target = uploadDirectory.resolve(filename).normalize();
        if (!target.startsWith(uploadDirectory)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid file name");
        }

        // Unlike transferTo, copy refuses to replace an existing file.
        try (InputStream content = file.getInputStream()) {
            Files.copy(content, target);
        } catch (FileAlreadyExistsException error) {
            throw new UncheckedIOException("Storage name is already in use", error);
        } catch (IOException error) {
            deleteQuietly(target.toString());
            throw new UncheckedIOException("Could not store uploaded file", error);
        }

        return new StoredUpload(filename, target.toString().replace('\\', '/'));
    }

    /**
     * Opens a stored recording. The file must be a regular file directly inside
     * the upload directory; links are refused both when checking and when opening.
     * Callers must have checked ownership first.
     */
    public StoredFile open(String storageKey) {
        Matcher key = STORAGE_KEY.matcher(storageKey == null ? "" : storageKey);
        if (!key.matches()) {
            throw unavailable();
        }
        Path target = uploadDirectory.resolve(storageKey);
        try {
            boolean regular = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
                    .isRegularFile();
            if (!regular || !target.toRealPath().getParent().equals(uploadDirectory.toRealPath())) {
                log.warn("Refused a stored recording that is not a regular file in the upload directory");
                throw unavailable();
            }
            SeekableByteChannel channel =
                    Files.newByteChannel(target, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            try {
                return new StoredFile(Channels.newInputStream(channel), channel.size(),
                        key.group(1) == null ? "" : key.group(1));
            } catch (IOException error) {
                channel.close();
                throw error;
            }
        } catch (IOException error) {
            // The exception text contains the server path, so only its type is logged.
            log.warn("Could not open a stored recording: {}", error.getClass().getSimpleName());
            throw unavailable();
        }
    }

    public static boolean isStorageKey(String value) {
        return value != null && STORAGE_KEY.matcher(value).matches();
    }

    /** Whether this key and recorded path both name one file directly inside the upload directory. */
    public boolean isOwnFile(String storageKey, String recordedPath) {
        if (!isStorageKey(storageKey)) {
            return false;
        }
        try {
            return recordedPath == null || Paths.get(recordedPath).toAbsolutePath().normalize()
                    .equals(uploadDirectory.resolve(storageKey));
        } catch (InvalidPathException error) {
            return false;
        }
    }

    /**
     * Removes a stored recording. A file that is already gone is not an error,
     * so this can be repeated; a missing upload directory is, because the files
     * may only be temporarily out of reach.
     */
    public void delete(String storageKey) throws IOException {
        if (!isOwnFile(storageKey, null)) {
            throw new IOException("Not a stored recording name");
        }
        Path target = uploadDirectory.toRealPath().resolve(storageKey);
        for (int attempt = 1; ; attempt++) {
            try {
                deleteRegularFile(target);
                return;
            } catch (AccessDeniedException error) {
                // Windows also says this while another request is deleting the same file.
                if (attempt == DELETE_ATTEMPTS) {
                    throw error;
                }
                pause(error);
            }
        }
    }

    private static void pause(AccessDeniedException error) throws AccessDeniedException {
        try {
            Thread.sleep(DELETE_RETRY_MILLIS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw error;
        }
    }

    private static void deleteRegularFile(Path target) throws IOException {
        try {
            if (!Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
                throw new IOException("Not a regular file");
            }
        } catch (NoSuchFileException alreadyGone) {
            return;
        }
        Files.deleteIfExists(target);
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.NOT_FOUND, "Recording file is unavailable");
    }

    /**
     * Removes a file previously returned by {@link #store(MultipartFile)} when a
     * later pipeline stage (ML inference, report generation) fails. Confined to
     * the configured upload directory so a caller cannot delete arbitrary paths.
     */
    public void deleteQuietly(String absolutePath) {
        if (absolutePath == null || absolutePath.isBlank()) {
            return;
        }
        try {
            Path target = Paths.get(absolutePath).toAbsolutePath().normalize();
            if (target.startsWith(uploadDirectory)) {
                Files.deleteIfExists(target);
            }
        } catch (IOException | RuntimeException ignored) {
            // Best-effort cleanup; the original pipeline error is more important.
        }
    }

    private static String storedExtension(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        int dot = originalFilename.lastIndexOf('.');
        if (dot < 0 || dot == originalFilename.length() - 1) {
            return "";
        }
        String extension = originalFilename.substring(dot);
        return extension.matches("\\.[A-Za-z0-9]{1,10}") ? extension : "";
    }
}
