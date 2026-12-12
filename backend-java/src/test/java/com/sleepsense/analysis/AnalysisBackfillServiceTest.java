package com.sleepsense.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.sleepsense.files.FileDocument;
import com.sleepsense.files.FileRepository;
import com.sleepsense.user.UserDocument;
import com.sleepsense.user.UserRepository;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

class AnalysisBackfillServiceTest {

    private static final ObjectId USER_ID = new ObjectId("507f1f77bcf86cd799439011");
    private static final ObjectId FIRST_FILE = new ObjectId("507f1f77bcf86cd799439012");
    private static final ObjectId SECOND_FILE = new ObjectId("507f1f77bcf86cd799439013");

    private UserRepository users;
    private FileRepository files;
    private AnalysisRepository analyses;
    private AnalysisBackfillService service;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        files = mock(FileRepository.class);
        analyses = mock(AnalysisRepository.class);
        service = new AnalysisBackfillService(users, files, analyses, new AnalysisMapper());
    }

    @Test
    void createsOnlyMissingAnalyses() {
        UserDocument user = user(FIRST_FILE, SECOND_FILE);
        FileDocument secondFile = file(SECOND_FILE, "night.pt", List.of(0, 2, 2, 3));
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(analyses.existsByUserIdAndRecordingId(USER_ID, FIRST_FILE)).thenReturn(true);
        when(analyses.existsByUserIdAndRecordingId(USER_ID, SECOND_FILE)).thenReturn(false);
        when(files.findById(SECOND_FILE)).thenReturn(Optional.of(secondFile));
        when(analyses.save(any(AnalysisDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        int created = service.ensureForUser(USER_ID);

        assertEquals(1, created);
        verify(files, never()).findById(FIRST_FILE);

        ArgumentCaptor<AnalysisDocument> saved = ArgumentCaptor.forClass(AnalysisDocument.class);
        verify(analyses).save(saved.capture());
        AnalysisDocument document = saved.getValue();
        assertEquals(USER_ID, document.getUserId());
        assertEquals(SECOND_FILE, document.getRecordingId());
        assertEquals("night.pt", document.getFileName());
        assertEquals(List.of(0, 2, 2, 3), document.getPredictions());
        assertEquals("legacy", document.getModelVersion());
        assertEquals(AnalysisMapper.SOURCE_LEGACY, document.getSource());
        assertEquals(secondFile.getCreatedAt(), document.getCreatedAt());
        assertEquals(secondFile.getUpdatedAt(), document.getUpdatedAt());
        assertEquals(75.0, document.getSleepEfficiencyPercent());

        @SuppressWarnings("unchecked")
        Map<String, Object> metrics = (Map<String, Object>) document.getMetrics();
        assertEquals(120L, metrics.get("totalDurationSeconds"));
        assertEquals(0, metrics.get("awakenings"));
    }

    @Test
    void toleratesAConcurrentInsertRace() {
        UserDocument user = user(SECOND_FILE);
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(files.findById(SECOND_FILE)).thenReturn(Optional.of(file(SECOND_FILE, "night.pt", List.of())));
        when(analyses.existsByUserIdAndRecordingId(USER_ID, SECOND_FILE)).thenReturn(false);
        when(analyses.save(any(AnalysisDocument.class)))
                .thenThrow(new DuplicateKeyException("already backfilled"));

        assertEquals(0, service.ensureForUser(USER_ID));
    }

    @Test
    void skipsReferencesToMissingFiles() {
        UserDocument user = user(SECOND_FILE);
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));
        when(files.findById(SECOND_FILE)).thenReturn(Optional.empty());

        assertEquals(0, service.ensureForUser(USER_ID));
        verify(analyses, never()).save(any());
    }

    @Test
    void ignoresNullUserAndNullFileList() {
        assertEquals(0, service.ensureForUser(null));

        UserDocument user = new UserDocument();
        user.setId(USER_ID);
        user.setFiles(null);
        when(users.findById(USER_ID)).thenReturn(Optional.of(user));

        assertEquals(0, service.ensureForUser(USER_ID));
    }

    @Test
    void backfillsEveryUser() {
        UserDocument first = user(SECOND_FILE);
        UserDocument second = user(FIRST_FILE);
        when(users.findAll()).thenReturn(List.of(first, second));
        when(files.findById(SECOND_FILE)).thenReturn(Optional.of(file(SECOND_FILE, "a.pt", List.of())));
        when(files.findById(FIRST_FILE)).thenReturn(Optional.of(file(FIRST_FILE, "b.pt", List.of())));
        when(analyses.save(any(AnalysisDocument.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(2, service.backfillAll());
    }

    private static UserDocument user(ObjectId... fileIds) {
        UserDocument user = new UserDocument();
        user.setId(USER_ID);
        user.setName("Ada");
        user.setEmail("ada@example.com");
        user.setPassword("secret");
        user.setFiles(new ArrayList<>(List.of(fileIds)));
        return user;
    }

    private static FileDocument file(ObjectId id, String name, List<Integer> predictions) {
        FileDocument file = new FileDocument();
        file.setId(id);
        file.setPath("/app/uploads/" + name);
        file.setReport("Report");
        file.setPredictions(predictions);
        file.setSleepRating("7.5");
        file.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        file.setUpdatedAt(Instant.parse("2026-01-01T00:05:00Z"));
        return file;
    }
}
