package com.sleepsense.support;

import java.nio.charset.StandardCharsets;

import org.springframework.mock.web.MockMultipartFile;

/** A tiny synthetic upload that passes validation. It contains no EEG data. */
public final class SampleRecording {

    private SampleRecording() {
    }

    public static MockMultipartFile npy() {
        String header = "{'descr': '<f4', 'fortran_order': False, 'shape': (0, 3000), }";
        String content = "\u0093NUMPY\u0001\u0000" + (char) header.length() + '\u0000' + header;
        return new MockMultipartFile("file", "night.npy", "application/octet-stream",
                content.getBytes(StandardCharsets.ISO_8859_1));
    }
}
