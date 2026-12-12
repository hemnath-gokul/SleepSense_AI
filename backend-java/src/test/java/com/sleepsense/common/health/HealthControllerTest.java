package com.sleepsense.common.health;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class HealthControllerTest {

    private MongoDatabase database;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        database = mock(MongoDatabase.class);
        when(mongoTemplate.getDb()).thenReturn(database);
        mockMvc = MockMvcBuilders.standaloneSetup(new HealthController(new HealthService(mongoTemplate)))
                .build();
    }

    @Test
    void returns200WhenMongoPingSucceeds() throws Exception {
        when(database.runCommand(any(Document.class))).thenReturn(new Document("ok", 1));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.db").value("connected"));
    }

    @Test
    void returns503WhenMongoPingFails() throws Exception {
        when(database.runCommand(any(Document.class))).thenThrow(new RuntimeException("unreachable"));

        mockMvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("degraded"))
                .andExpect(jsonPath("$.db").value("disconnected"));
    }
}
