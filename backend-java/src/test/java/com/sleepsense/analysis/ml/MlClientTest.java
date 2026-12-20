package com.sleepsense.analysis.ml;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.sleepsense.common.config.MlProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class MlClientTest {

    private WireMockServer server;
    private MlClient client;

    @BeforeEach
    void setUp() {
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        server.start();
        MlProperties properties = new MlProperties(server.baseUrl(), 1_000, 5_000);
        RestClient restClient = new MlClientConfig().mlRestClient(RestClient.builder(), properties);
        client = new MlClient(restClient);
    }

    @AfterEach
    void tearDown() {
        server.stop();
    }

    @Test
    void readsHealthAndModelVersion() {
        server.stubFor(get(urlPathEqualTo("/health"))
                .willReturn(okJson("{\"status\":\"ok\",\"model_version\":\"test-v1\"}")));

        MlHealthResponse health = client.health();

        assertEquals("ok", health.status());
        assertEquals("test-v1", health.modelVersion());
    }

    @Test
    void paginatesPredictionsAndSkipsSamples() {
        server.stubFor(post(urlPathEqualTo("/predict"))
                .withQueryParam("page", equalTo("1"))
                .withQueryParam("page_size", equalTo("2000"))
                .willReturn(okJson(
                        "{\"predictions\":[0,2],\"total_trials\":3,\"samples\":[[1,2,3]]}")));
        server.stubFor(post(urlPathEqualTo("/predict"))
                .withQueryParam("page", equalTo("2"))
                .withQueryParam("page_size", equalTo("2000"))
                .willReturn(okJson(
                        "{\"predictions\":[4],\"total_trials\":3,\"samples\":[[4,5,6]]}")));

        List<Integer> predictions = client.predictAll("/app/uploads/night.pt");

        assertEquals(List.of(0, 2, 4), predictions);
        server.verify(2, postRequestedFor(urlPathEqualTo("/predict")));
    }

    @Test
    void stopsAfterOnePageWhenTotalIsKnown() {
        server.stubFor(post(urlPathEqualTo("/predict"))
                .willReturn(okJson("{\"predictions\":[1,1],\"total_trials\":2}")));

        assertEquals(List.of(1, 1), client.predictAll("/app/uploads/night.pt"));
        server.verify(1, postRequestedFor(urlPathEqualTo("/predict")));
    }

    @Test
    void trimsUnexpectedExtraPredictionsToTotal() {
        server.stubFor(post(urlPathEqualTo("/predict"))
                .willReturn(okJson("{\"predictions\":[0,1,2],\"total_trials\":2}")));

        assertEquals(List.of(0, 1), client.predictAll("/app/uploads/night.pt"));
    }

    @Test
    void generatesSleepReport() {
        server.stubFor(post(urlPathEqualTo("/generate_sleep_report"))
                .willReturn(okJson("{\"sleep_report\":\"Rested\"}")));

        assertEquals("Rested", client.generateReport(List.of(0, 1, 2)).sleepReport());
    }

    @Test
    void mapsClientErrorsAndDoesNotRetryThem() {
        server.stubFor(post(urlPathEqualTo("/predict"))
                .willReturn(aResponse().withStatus(400).withBody("{\"detail\":\"unreadable\"}")));

        assertThrows(MlRequestException.class, () -> client.predictAll("/app/uploads/broken.pt"));
        server.verify(1, postRequestedFor(urlPathEqualTo("/predict")));
    }

    @Test
    void sendsInternalTokenAndReadsReadinessFields() {
        MlProperties properties = new MlProperties(server.baseUrl(), 1_000, 5_000, "s3cret", true);
        RestClient restClient = new MlClientConfig().mlRestClient(RestClient.builder(), properties);
        MlClient secured = new MlClient(restClient);
        server.stubFor(get(urlPathEqualTo("/health"))
                .withHeader("X-Internal-Token", equalTo("s3cret"))
                .willReturn(okJson("""
                        {"status":"ok","model_version":"temporal-v1","degraded":false,
                         "ready":true,"backend":"onnx","prediction_mode":"raw"}
                        """)));

        MlHealthResponse health = secured.health();

        assertEquals("temporal-v1", health.modelVersion());
        assertEquals(false, health.degraded());
        assertEquals(true, health.ready());
        assertEquals("onnx", health.backend());
        assertEquals("raw", health.predictionMode());
    }

    @Test
    void readsPredictionModeAndBackendFromPredict() {
        server.stubFor(post(urlPathEqualTo("/predict"))
                .willReturn(okJson("""
                        {"predictions":[1,2],"total_trials":2,
                         "prediction_mode":"raw","inference_backend":"onnx"}
                        """)));

        MlClient.MlPredictionResult result = client.predictAllWithMetadata("/app/uploads/night.npy");

        assertEquals(List.of(1, 2), result.predictions());
        assertEquals("raw", result.predictionMode());
        assertEquals("onnx", result.inferenceBackend());
    }

    @Test
    void mapsServerErrors() {
        server.stubFor(get(urlPathEqualTo("/health"))
                .willReturn(aResponse().withStatus(500).withBody("{\"detail\":\"boom\"}")));

        assertThrows(MlServerException.class, client::health);
    }

    @Test
    void surfacesTransportFailures() {
        server.stop();

        assertThrows(ResourceAccessException.class, client::health);
    }

    @Test
    void uploadsInputForEachPage(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = java.nio.file.Files.writeString(dir.resolve("night.npy"), "demo-data");
        org.springframework.test.util.ReflectionTestUtils.setField(client, "uploadInput", true);
        server.stubFor(post(urlPathEqualTo("/predict-upload")).withQueryParam("page", equalTo("1")).willReturn(okJson("{\"predictions\":[0,2],\"total_trials\":3}")));
        server.stubFor(post(urlPathEqualTo("/predict-upload")).withQueryParam("page", equalTo("2")).willReturn(okJson("{\"predictions\":[4],\"total_trials\":3}")));
        assertEquals(List.of(0, 2, 4), client.predictAll(file.toString()));
        server.verify(2, postRequestedFor(urlPathEqualTo("/predict-upload")).withHeader("Content-Type", com.github.tomakehurst.wiremock.client.WireMock.matching("multipart/form-data.*")).withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.containing("demo-data")).withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.containing("filename=\"night.npy\"")));
        server.verify(1, postRequestedFor(urlPathEqualTo("/predict-upload")).withQueryParam("page", equalTo("1")).withQueryParam("page_size", equalTo("2000")));
        server.verify(1, postRequestedFor(urlPathEqualTo("/predict-upload")).withQueryParam("page", equalTo("2")).withQueryParam("page_size", equalTo("2000")));
    }
}
