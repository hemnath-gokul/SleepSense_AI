package com.sleepsense.files;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import com.sleepsense.files.dto.UploadResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Stores a multipart EEG recording on disk and returns the absolute path plus
 * public URL, matching the legacy Multer handler.
 *
 * <p>Untrusted uploads are validated by {@link EegUploadValidator} before any
 * bytes are written. The extension allowlist and size cap are configuration
 * driven; production removes the legacy {@code .pt} pickle entry.</p>
 */
@Service
public class UploadService {

    private static final String PUBLIC_PREFIX = "/uploads/";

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

    public UploadResponse store(MultipartFile file) {
        validator.validate(file);

        String filename = System.currentTimeMillis() + storedExtension(file.getOriginalFilename());
        Path target = uploadDirectory.resolve(filename).normalize();
        if (!target.startsWith(uploadDirectory)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid file name");
        }

        try {
            file.transferTo(target);
        } catch (IOException error) {
            throw new UncheckedIOException("Could not store uploaded file", error);
        }

        String absolutePath = target.toString().replace('\\', '/');
        return new UploadResponse(absolutePath, "/uploads/" + filename);
    }

    /**
     * Confines a client-supplied path to the upload directory. Used by the
     * legacy {@code /files/create} route so it cannot reference arbitrary server
     * files. The public {@code /uploads/<name>} URL returned by {@link #store} is
     * accepted as well, because that is what the frontend sends back.
     */
    public String confinePath(String requestedPath) {
        if (requestedPath == null || requestedPath.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "All fields are required");
        }
        Path candidate;
        try {
            candidate = requestedPath.startsWith(PUBLIC_PREFIX)
                    ? uploadDirectory.resolve(requestedPath.substring(PUBLIC_PREFIX.length()))
                    : Paths.get(requestedPath);
        } catch (RuntimeException error) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid file path");
        }
        Path resolved = candidate.isAbsolute()
                ? candidate.toAbsolutePath().normalize()
                : uploadDirectory.resolve(candidate).normalize();
        if (!resolved.startsWith(uploadDirectory) || !Files.isRegularFile(resolved)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "File is outside the upload directory");
        }
        return resolved.toString().replace('\\', '/');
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
