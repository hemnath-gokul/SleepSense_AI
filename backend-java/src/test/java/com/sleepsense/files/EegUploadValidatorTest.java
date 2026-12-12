package com.sleepsense.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.sleepsense.common.config.AppProperties;
import com.sleepsense.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

class EegUploadValidatorTest {

    private static final String HEADER = """
            {"channels":1,"dtype":"float32","epoch_samples":3000,"format":"sleepsense-eeg",
             "sample_rate_hz":1000,"shape":[2,3000],"version":1}""".replace("\n", "");

    @Test
    void acceptsValidSseeg() {
        EegUploadValidator validator = validator(64);
        String extension = validator.validate(file("night.sseeg", sseeg(2)));
        assertEquals(".sseeg", extension);
    }

    @Test
    void rejectsWrongMagic() {
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.sseeg", "NOPE".getBytes(StandardCharsets.US_ASCII))));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void rejectsWrongSchema() {
        String header = HEADER.replace("\"sample_rate_hz\":1000", "\"sample_rate_hz\":500");
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.sseeg", sseegWithHeader(header, 24000))));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void rejectsPayloadLengthMismatch() {
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.sseeg", sseegWithHeader(HEADER, 10))));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void rejectsUnsupportedExtension() {
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.txt", new byte[]{1, 2, 3})));
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, error.getStatus());
    }

    @Test
    void rejectsOversizedFile() {
        byte[] payload = new byte[2 * 1024 * 1024];
        ApiException error = assertThrows(ApiException.class,
                () -> validator(1).validate(file("night.npy", payload)));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, error.getStatus());
    }

    @Test
    void rejectsObjectNpy() {
        String header = "{'descr': '|O', 'fortran_order': False, 'shape': (2,), }";
        byte[] data = npy(header);
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.npy", data)));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    @Test
    void acceptsFloatNpyHeader() {
        byte[] data = npy("{'descr': '<f4', 'fortran_order': False, 'shape': (2, 3000), }");
        assertEquals(".npy", validator(64).validate(file("night.npy", data)));
    }

    @Test
    void rejectsEdfWithTooManySignals() {
        byte[] data = new byte[600];
        data[0] = '0';
        putAscii(data, 184, 8, "512");
        putAscii(data, 252, 4, "99");
        ApiException error = assertThrows(ApiException.class,
                () -> validator(64).validate(file("night.edf", data)));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
    }

    private static EegUploadValidator validator(long maxMb) {
        AppProperties properties = new AppProperties(
                new AppProperties.Cors("*"),
                new AppProperties.Uploads("uploads", maxMb, List.of(".sseeg", ".npy", ".edf"), true),
                new AppProperties.Security("", false),
                new AppProperties.RateLimit(10, 1, 20));
        return new EegUploadValidator(properties);
    }

    private static MockMultipartFile file(String name, byte[] data) {
        return new MockMultipartFile("file", name, "application/octet-stream", data);
    }

    private static byte[] sseeg(int epochs) {
        return sseegWithHeader(HEADER, epochs * 3000 * 4);
    }

    private static byte[] sseegWithHeader(String header, int payloadBytes) {
        byte[] headerBytes = header.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("SSEEGv1\n".getBytes(StandardCharsets.US_ASCII));
        out.write(headerBytes.length & 0xff);
        out.write((headerBytes.length >> 8) & 0xff);
        out.write((headerBytes.length >> 16) & 0xff);
        out.write((headerBytes.length >> 24) & 0xff);
        out.writeBytes(headerBytes);
        out.writeBytes(new byte[payloadBytes]);
        return out.toByteArray();
    }

    private static byte[] npy(String header) {
        byte[] headerBytes = header.getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x93);
        out.writeBytes("NUMPY".getBytes(StandardCharsets.US_ASCII));
        out.write(1);
        out.write(0);
        out.write(headerBytes.length & 0xff);
        out.write((headerBytes.length >> 8) & 0xff);
        out.writeBytes(headerBytes);
        return out.toByteArray();
    }

    private static void putAscii(byte[] target, int offset, int width, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, target, offset, Math.min(width, bytes.length));
    }
}
