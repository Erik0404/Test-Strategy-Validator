package org.thesis.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;

public class AiClient {
    private static final String TS_SERVER_URL = "http://localhost:3000/generate-validated-scenario";
    private static final String PLAIN_SERVER_URL = "http://localhost:3000/generate-plain-strategy";
    private final HttpClient client;
    private final ObjectMapper mapper;

    public AiClient() {
        this.client = HttpClient.newHttpClient();
        this.mapper = new ObjectMapper();
    }

    public String getTestStrategy(String requirement, String metaModel, String lastError, String model)
            throws IOException, InterruptedException {
        Map<String, String> payload = new HashMap<>();
        payload.put("requirement", requirement);
        payload.put("metaModel", metaModel);
        payload.put("model", model);
        if (lastError != null && !lastError.isEmpty()) {
            payload.put("lastError", lastError);
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(TS_SERVER_URL))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return response.body();
    }

    public String getPlainStrategy(String requirement, String model) throws IOException, InterruptedException {
        // Alapmeres: csak a kovetelmeny megy at, metamodell es ellenorzes nelkul.
        Map<String, String> payload = new HashMap<>();
        payload.put("requirement", requirement);
        payload.put("model", model);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(PLAIN_SERVER_URL))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }
}