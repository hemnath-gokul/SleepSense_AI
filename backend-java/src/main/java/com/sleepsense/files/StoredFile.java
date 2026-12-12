package com.sleepsense.files;

import java.io.InputStream;

/**
 * An open recording file. The receiver must close {@code content}.
 *
 * @param extension including the dot, or empty
 */
public record StoredFile(InputStream content, long size, String extension) {
}
