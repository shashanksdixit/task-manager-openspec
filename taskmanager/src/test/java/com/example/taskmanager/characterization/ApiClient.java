package com.example.taskmanager.characterization;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Minimal real-HTTP client for characterization tests. Never throws on 4xx/5xx: every call
 * returns the raw status, headers and body so they can be asserted exactly.
 */
final class ApiClient {

    static final Pattern LOCAL_DATE_TIME =
            Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?$");
    static final Pattern LOCAL_DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    static final String[] TASK_FIELDS =
            {"id", "title", "description", "priority", "status", "dueDate", "createdAt", "updatedAt"};
    static final String[] ERROR_FIELDS = {"timestamp", "status", "error", "message", "messages"};

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestClient client;

    ApiClient(int port) {
        HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        this.client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory(httpClient))
                .build();
    }

    HttpResult send(HttpMethod method, String path, String rawBody, MediaType contentType, MediaType accept) {
        RestClient.RequestBodySpec spec = client.method(method).uri(path);
        if (accept != null) {
            spec.accept(accept);
        }
        if (rawBody != null) {
            spec.contentType(contentType);
            spec.body(rawBody);
        }
        return spec.exchange((request, response) -> {
            HttpHeaders headers = new HttpHeaders();
            headers.putAll(response.getHeaders());
            String body = new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8);
            return new HttpResult(response.getStatusCode().value(), headers, body);
        });
    }

    HttpResult get(String path) {
        return send(HttpMethod.GET, path, null, null, null);
    }

    HttpResult postJson(String path, String json) {
        return send(HttpMethod.POST, path, json, MediaType.APPLICATION_JSON, null);
    }

    HttpResult putJson(String path, String json) {
        return send(HttpMethod.PUT, path, json, MediaType.APPLICATION_JSON, null);
    }

    HttpResult patchJson(String path, String json) {
        return send(HttpMethod.PATCH, path, json, MediaType.APPLICATION_JSON, null);
    }

    HttpResult delete(String path) {
        return send(HttpMethod.DELETE, path, null, null, null);
    }

    /** Creates a task via POST and returns the server-assigned id. */
    long createTask(String json) {
        HttpResult r = postJson("/api/tasks", json);
        assertThat(r.status()).as("setup POST failed: %s", r.body()).isEqualTo(201);
        return r.json().get("id").asLong();
    }

    /** Returns an id guaranteed not to exist: created, then deleted. */
    long missingId() {
        long id = createTask("{\"title\":\"to be deleted\"}");
        assertThat(delete("/api/tasks/" + id).status()).isEqualTo(204);
        return id;
    }

    /** Common assertions for every GlobalExceptionHandler.ErrorResponse body. */
    static JsonNode assertErrorBody(HttpResult r, int status, String error) {
        assertThat(r.status()).as("status, body=%s", r.body()).isEqualTo(status);
        assertThat(r.contentType()).isEqualTo("application/json");
        assertThat(r.fieldNames()).containsExactlyInAnyOrder(ERROR_FIELDS);
        JsonNode b = r.json();
        assertThat(b.get("status").asInt()).isEqualTo(status);
        assertThat(b.get("error").asText()).isEqualTo(error);
        assertThat(b.get("timestamp").asText()).matches(LOCAL_DATE_TIME);
        return b;
    }

    record HttpResult(int status, HttpHeaders headers, String body) {

        JsonNode json() {
            try {
                return MAPPER.readTree(body);
            } catch (JsonProcessingException e) {
                throw new AssertionError("Body is not JSON: " + body, e);
            }
        }

        Set<String> fieldNames() {
            Set<String> names = new LinkedHashSet<>();
            json().fieldNames().forEachRemaining(names::add);
            return names;
        }

        String contentType() {
            return headers.getFirst(HttpHeaders.CONTENT_TYPE);
        }
    }
}
