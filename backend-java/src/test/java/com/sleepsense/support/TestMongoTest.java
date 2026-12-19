package com.sleepsense.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class TestMongoTest {

    @Test
    void acceptsAThrowawayServer() {
        assertEquals("mongodb://127.0.0.1:27999", TestMongo.requireThrowaway("mongodb://127.0.0.1:27999"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "mongodb://localhost",
            "mongodb://localhost:27017",
            "mongodb://127.0.0.1:27999/sleepdb",
            "mongodb://db.example.test:27999",
            "mongodb://127.0.0.1:27999,127.0.0.1:27017"})
    void refusesAnythingThatCouldBeARealDatabase(String uri) {
        assertThrows(IllegalStateException.class, () -> TestMongo.requireThrowaway(uri));
    }
}
