package com.sleepsense.files;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates an untrusted EEG upload before it is written to disk.
 *
 * <p>Safe containers are checked structurally: {@code .sseeg} (strict JSON
 * header + exact payload length), {@code .npy} (no object dtype), and
 * {@code .edf} (bounded header/signals). Legacy {@code .pt} pickles cannot be
 * inspected safely; they are accepted only when the deployment explicitly keeps
 * {@code .pt} in {@code app.uploads.allowed-extensions}. Production removes it.</p>
 */
public class EegUploadValidator {

    static final byte[] SSEEG_MAGIC = "SSEEGv1\n".getBytes(StandardCharsets.US_ASCII);
    static final int SSEEG_HEADER_LIMIT = 64 * 1024;
    static final int MAX_EPOCHS = 20_000;
    static final int MAX_EDF_SIGNALS = 64;
    private static final Set<String> SSEEG_KEYS = Set.of(
            "format", "version", "sample_rate_hz", "epoch_samples",
            "channels", "dtype", "shape");

    private final AppProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EegUploadValidator(AppProperties properties) {
        this.properties = properties;
    }

    public String validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No file uploaded");
        }

        long maxBytes = properties.uploads().maxSizeMb() * 1024L * 1024L;
        if (file.getSize() > maxBytes) {
            throw tooLarge();
        }
        String extension = extensionOf(file.getOriginalFilename());
        if (!properties.uploads().allows(extension)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported recording type. Use .sseeg, .npy, or .edf.");
        }

        try {
            byte[] data = file.getBytes();
            if (data.length > maxBytes) {
                throw tooLarge();
            }
            switch (extension) {
                case ".sseeg" -> validateSseeg(data);
                case ".npy" -> validateNpy(data);
                case ".edf" -> validateEdf(data);
                default -> {
                    // Legacy .pt: only reachable when explicitly allowed above.
                }
            }
        } catch (IOException error) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Could not read the uploaded file");
        }
        return extension;
    }

    private ApiException tooLarge() {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,
                "File too large. Maximum upload size is " + properties.uploads().maxSizeMb() + " MB.");
    }

    static String extensionOf(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        int dot = originalFilename.lastIndexOf('.');
        if (dot < 0 || dot == originalFilename.length() - 1) {
            return "";
        }
        String extension = originalFilename.substring(dot).toLowerCase(Locale.ROOT);
        return extension.matches("\\.[a-z0-9]{1,10}") ? extension : "";
    }

    private void validateSseeg(byte[] data) {
        if (data.length < SSEEG_MAGIC.length + 4) {
            throw badRequest("Invalid .sseeg file");
        }
        for (int index = 0; index < SSEEG_MAGIC.length; index++) {
            if (data[index] != SSEEG_MAGIC[index]) {
                throw badRequest("Invalid .sseeg magic");
            }
        }
        int headerLength = readLittleEndianInt(data, SSEEG_MAGIC.length);
        if (headerLength <= 0 || headerLength > SSEEG_HEADER_LIMIT) {
            throw badRequest("Invalid .sseeg header length");
        }
        int headerStart = SSEEG_MAGIC.length + 4;
        int headerEnd = headerStart + headerLength;
        if (headerEnd > data.length) {
            throw badRequest("Truncated .sseeg header");
        }

        JsonNode header;
        try {
            header = objectMapper.readTree(data, headerStart, headerLength);
        } catch (IOException error) {
            throw badRequest("Invalid .sseeg header JSON");
        }
        if (header == null || !header.isObject()) {
            throw badRequest("Invalid .sseeg header");
        }
        List<String> keys = new ArrayList<>();
        header.fieldNames().forEachRemaining(keys::add);
        if (!Set.copyOf(keys).equals(SSEEG_KEYS) || keys.size() != SSEEG_KEYS.size()) {
            throw badRequest("Header keys do not match the .sseeg v1 schema");
        }
        if (!"sleepsense-eeg".equals(text(header, "format"))
                || intValue(header, "version") != 1
                || intValue(header, "sample_rate_hz") != 1000
                || intValue(header, "epoch_samples") != 3000
                || intValue(header, "channels") != 1
                || !"float32".equals(text(header, "dtype"))) {
            throw badRequest("Unsupported .sseeg v1 schema values");
        }

        JsonNode shape = header.get("shape");
        if (shape == null || !shape.isArray() || shape.size() != 2
                || !shape.get(0).isInt() || !shape.get(1).isInt()) {
            throw badRequest("Invalid .sseeg shape");
        }
        int epochs = shape.get(0).asInt();
        int samples = shape.get(1).asInt();
        if (samples != 3000) {
            throw badRequest("Invalid .sseeg shape");
        }
        if (epochs < 1 || epochs > MAX_EPOCHS) {
            throw badRequest("Invalid .sseeg epoch count");
        }
        long expected = (long) epochs * samples * 4L;
        long payload = data.length - headerEnd;
        if (payload != expected) {
            throw badRequest("Invalid .sseeg payload length");
        }
    }

    private void validateNpy(byte[] data) {
        byte[] magic = {(byte) 0x93, 'N', 'U', 'M', 'P', 'Y'};
        if (data.length < 10) {
            throw badRequest("Invalid .npy file");
        }
        for (int index = 0; index < magic.length; index++) {
            if (data[index] != magic[index]) {
                throw badRequest("Invalid .npy magic");
            }
        }
        int major = data[6] & 0xff;
        int headerLength;
        int headerStart;
        if (major == 1) {
            headerLength = (data[8] & 0xff) | ((data[9] & 0xff) << 8);
            headerStart = 10;
        } else {
            if (data.length < 12) {
                throw badRequest("Invalid .npy header");
            }
            headerLength = (data[8] & 0xff) | ((data[9] & 0xff) << 8)
                    | ((data[10] & 0xff) << 16) | ((data[11] & 0xff) << 24);
            headerStart = 12;
        }
        if (headerLength <= 0 || headerStart + headerLength > data.length) {
            throw badRequest("Invalid .npy header length");
        }
        String header = new String(data, headerStart, headerLength, StandardCharsets.ISO_8859_1);
        if (!header.contains("'descr'") && !header.contains("\"descr\"")) {
            throw badRequest("Invalid .npy header");
        }
        if (header.contains("|O") || header.contains("'O'") || header.contains("object")) {
            throw badRequest("Object .npy arrays are not supported");
        }
        if (!header.contains("f2") && !header.contains("f4") && !header.contains("f8")
                && !header.contains("i2") && !header.contains("i4") && !header.contains("u1")
                && !header.contains("u2") && !header.contains("u4")) {
            throw badRequest("Unsupported .npy dtype");
        }
    }

    private void validateEdf(byte[] data) {
        if (data.length < 256 || data[0] != '0') {
            throw badRequest("Invalid EDF file");
        }
        int signals = parseInt(data, 252, 4);
        if (signals <= 0 || signals > MAX_EDF_SIGNALS) {
            throw badRequest("Invalid EDF signal count");
        }
        long headerBytes = parseInt(data, 184, 8);
        if (headerBytes < 256L * (signals + 1) || headerBytes > data.length) {
            throw badRequest("Invalid EDF header size");
        }
    }

    private static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private static int readLittleEndianInt(byte[] data, int offset) {
        return (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8)
                | ((data[offset + 2] & 0xff) << 16) | ((data[offset + 3] & 0xff) << 24);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }

    private static int intValue(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || !value.isInt() ? Integer.MIN_VALUE : value.asInt();
    }

    private static int parseInt(byte[] data, int offset, int width) {
        String raw = new String(data, offset, width, StandardCharsets.US_ASCII).trim();
        try {
            return (int) Double.parseDouble(raw);
        } catch (NumberFormatException error) {
            return 0;
        }
    }
}
