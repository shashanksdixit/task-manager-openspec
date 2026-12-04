package com.example.taskmanager.characterization;

import static com.example.taskmanager.characterization.ApiClient.assertErrorBody;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.taskmanager.characterization.ApiClient.HttpResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

/**
 * Characterization of ERROR responses of /api/tasks as they behave today.
 * Records current behaviour, including warts; does not define desired behaviour.
 */
@CharacterizationSpringBootTest
class TaskApiErrorCharacterizationTest {

    private static final String NOT_FOUND = "Not Found";
    private static final String BAD_REQUEST = "Bad Request";
    private static final String INTERNAL = "Internal Server Error";

    @LocalServerPort
    int port;

    ApiClient api;

    @BeforeEach
    void setUp() {
        api = new ApiClient(port);
    }

    private static List<String> messages(JsonNode b) {
        List<String> out = new ArrayList<>();
        b.get("messages").forEach(n -> out.add(n.asText()));
        return out;
    }

    private static void assertNullMessages(JsonNode b) {
        assertThat(b.get("messages").isNull()).isTrue();
    }

    private static void assertNullMessage(JsonNode b) {
        assertThat(b.get("message").isNull()).isTrue();
    }

    // E1
    @Test
    void getMissingId_returns404_withNotFoundMessage_andNullMessages() {
        HttpResult r = api.get("/api/tasks/999999");

        JsonNode b = assertErrorBody(r, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).isEqualTo("Task not found with id: 999999");
        assertNullMessages(b);
    }

    // E2
    @Test
    void postBlankTitle_returns400_withTitleIsRequired_andNullMessage() {
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"   \"}");

        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("Title is required");
    }

    // E3
    @Test
    void postPastDueDate_returns400_withDueDateMustNotBeInPast() {
        String yesterday = LocalDate.now().minusDays(1).toString();
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"E3\",\"dueDate\":\"" + yesterday + "\"}");

        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("Due date must not be in the past");
    }

    // E4
    @Test
    void postTitle256Chars_returns400_withTitleLengthMessage() {
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"" + "a".repeat(256) + "\"}");

        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("Title must not exceed 255 characters");
    }

    // E4
    @Test
    void postDescription2001Chars_returns400_withDescriptionLengthMessage() {
        HttpResult r = api.postJson("/api/tasks",
                "{\"title\":\"E4 desc\",\"description\":\"" + "d".repeat(2001) + "\"}");

        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("Description must not exceed 2000 characters");
    }

    // E5
    @Test
    void postBlankTitleAndPastDueDate_returns400_withBothMessagesInAnyOrder() {
        String yesterday = LocalDate.now().minusDays(1).toString();
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"\",\"dueDate\":\"" + yesterday + "\"}");

        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactlyInAnyOrder(
                "Title is required", "Due date must not be in the past");
    }

    // E6
    @Test
    void postMalformedJson_returns500_andLeaksParserMessage() {
        HttpResult r = api.postJson("/api/tasks", "{\"title\": \"broken\",");

        // WART: a client syntax error is reported as a server error (500) and leaks Jackson parser internals.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText()).startsWith("JSON parse error: Unexpected end-of-input");
        assertNullMessages(b);
    }

    // E7
    @Test
    void postUnknownPriority_returns500_andLeaksEnumDeserializationMessage() {
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"E7\",\"priority\":\"URGENT\"}");

        // WART: invalid enum value is a client error but returns 500 and leaks the Java type name.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText())
                .contains("JSON parse error")
                .contains("com.example.taskmanager.model.Priority");
        assertNullMessages(b);
    }

    // E8
    @Test
    void postTextPlain_returns500_andLeaksMediaTypeMessage() {
        HttpResult r = api.send(HttpMethod.POST, "/api/tasks", "{\"title\":\"E8\"}", MediaType.TEXT_PLAIN, null);

        // WART: unsupported Content-Type should be 415, not 500.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText()).contains("Content-Type 'text/plain").contains("is not supported");
        assertNullMessages(b);
    }

    // E9
    @Test
    void listWithUnknownStatusFilter_returns500_andLeaksConversionMessage() {
        HttpResult r = api.get("/api/tasks?status=FOO");

        // WART: invalid query parameter should be 400, not 500; message leaks Java type names.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText())
                .startsWith("Method parameter 'status': Failed to convert")
                .contains("com.example.taskmanager.model.Status");
        assertNullMessages(b);
    }

    // E10
    @Test
    void getNonNumericId_returns500_andLeaksTypeMismatchMessage() {
        HttpResult r = api.get("/api/tasks/abc");

        // WART: malformed path id should be 400 (or 404), not 500; message leaks Java type names.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText())
                .startsWith("Method parameter 'id': Failed to convert")
                .contains("java.lang.Long");
        assertNullMessages(b);
    }

    // E11
    @Test
    void putBlankTitle_returns400_withDefaultMustNotBeBlankMessage() {
        long id = api.createTask("{\"title\":\"E11\"}");

        HttpResult r = api.putJson("/api/tasks/" + id, "{\"title\":\"\"}");

        // WART: same rule as POST but a different, generic message ("must not be blank" vs "Title is required").
        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("must not be blank");
    }

    // E12
    @Test
    void putTitle300Chars_returns500_atCommit_withGenericCommitFailureMessage() {
        long id = api.createTask("{\"title\":\"E12\"}");

        HttpResult r = api.putJson("/api/tasks/" + id, "{\"title\":\"" + "t".repeat(300) + "\"}");

        // WART: UpdateTaskRequest has no @Size; the entity constraint fires at commit -> 500 with an opaque
        // "Could not commit JPA transaction" (TransactionSystemException) instead of a 400 naming the field.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText()).isEqualTo("Could not commit JPA transaction");
        assertNullMessages(b);
        assertThat(api.get("/api/tasks/" + id).json().get("title").asText()).isEqualTo("E12");
    }

    // E13
    @Test
    void putPastDueDate_returns200_andAcceptsPastDate() {
        long id = api.createTask("{\"title\":\"E13\"}");
        String yesterday = LocalDate.now().minusDays(1).toString();

        HttpResult r = api.putJson("/api/tasks/" + id, "{\"title\":\"E13\",\"dueDate\":\"" + yesterday + "\"}");

        // WART: POST rejects a past dueDate but PUT stores it; the rule is bypassed via update.
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().get("dueDate").asText()).isEqualTo(yesterday);
        assertThat(api.get("/api/tasks/" + id).json().get("dueDate").asText()).isEqualTo(yesterday);
    }

    // E14
    @Test
    void putWithoutPriority_returns200_andPriorityBecomesNull() {
        String due = LocalDate.now().plusDays(2).toString();
        long id = api.createTask(
                "{\"title\":\"E14\",\"description\":\"d\",\"priority\":\"HIGH\",\"dueDate\":\"" + due + "\"}");

        HttpResult r = api.putJson("/api/tasks/" + id, "{\"title\":\"E14 only title\"}");

        assertThat(r.status()).isEqualTo(200);
        JsonNode b = r.json();
        // WART: omitted priority is stored as null, whereas POST defaults it to MEDIUM; tasks end up with no priority.
        assertThat(b.get("priority").isNull()).isTrue();
        // BEHAVIOUR: PUT is full replace
        assertThat(b.get("description").isNull()).isTrue();
        assertThat(b.get("dueDate").isNull()).isTrue();
        JsonNode reread = api.get("/api/tasks/" + id).json();
        assertThat(reread.get("priority").isNull()).isTrue();
        assertThat(reread.get("description").isNull()).isTrue();
        assertThat(reread.get("dueDate").isNull()).isTrue();
    }

    // E15
    @Test
    void putMissingId_returns404() {
        long id = api.missingId();

        HttpResult r = api.putJson("/api/tasks/" + id, "{\"title\":\"valid\"}");

        JsonNode b = assertErrorBody(r, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).isEqualTo("Task not found with id: " + id);
        assertNullMessages(b);
    }

    // E15
    @Test
    void patchStatusMissingId_returns404() {
        long id = api.missingId();

        HttpResult r = api.patchJson("/api/tasks/" + id + "/status", "{\"status\":\"COMPLETE\"}");

        JsonNode b = assertErrorBody(r, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).isEqualTo("Task not found with id: " + id);
        assertNullMessages(b);
    }

    // E15
    @Test
    void deleteMissingId_returns404() {
        long id = api.missingId();

        HttpResult r = api.delete("/api/tasks/" + id);

        JsonNode b = assertErrorBody(r, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).isEqualTo("Task not found with id: " + id);
        assertNullMessages(b);
    }

    // E15
    @Test
    void deleteTwice_returns204ThenNotFound() {
        long id = api.createTask("{\"title\":\"E15 twice\"}");

        assertThat(api.delete("/api/tasks/" + id).status()).isEqualTo(204);
        HttpResult second = api.delete("/api/tasks/" + id);

        JsonNode b = assertErrorBody(second, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).isEqualTo("Task not found with id: " + id);
    }

    // E16
    @Test
    void patchEmptyBody_returns400_withMustNotBeNull() {
        long id = api.createTask("{\"title\":\"E16 empty\"}");

        HttpResult r = api.patchJson("/api/tasks/" + id + "/status", "{}");

        // WART: generic default message with no field name; client cannot tell which field is wrong.
        JsonNode b = assertErrorBody(r, 400, BAD_REQUEST);
        assertNullMessage(b);
        assertThat(messages(b)).containsExactly("must not be null");
    }

    // E16
    @Test
    void patchUnknownStatusDone_returns500_andLeaksEnumDeserializationMessage() {
        long id = api.createTask("{\"title\":\"E16 done\"}");

        HttpResult r = api.patchJson("/api/tasks/" + id + "/status", "{\"status\":\"DONE\"}");

        // WART: invalid status value is a client error but returns 500 and leaks the Java type name.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText())
                .contains("JSON parse error")
                .contains("com.example.taskmanager.model.Status");
        assertNullMessages(b);
    }

    // E17
    @Test
    void deleteOnCollection_returns500_insteadOf405() {
        HttpResult r = api.delete("/api/tasks");

        // WART: unsupported method should be 405 with an Allow header, not 500.
        JsonNode b = assertErrorBody(r, 500, INTERNAL);
        assertThat(b.get("message").asText()).contains("Request method 'DELETE' is not supported");
        assertNullMessages(b);
    }

    // E18
    @Test
    void getUnknownApiPath_returns404_viaNoResourceFoundHandler_withStaticResourceMessage() {
        HttpResult r = api.get("/api/unknown");

        // WART: unknown API path is reported as a missing *static resource*, exposing the catch-all resource handler.
        JsonNode b = assertErrorBody(r, 404, NOT_FOUND);
        assertThat(b.get("message").asText()).contains("No static resource").contains("api/unknown");
        assertNullMessages(b);
    }

    // E19
    @Test
    void getByIdWithAcceptXml_returns406_withEmptyBody() {
        long id = api.createTask("{\"title\":\"E19\"}");

        HttpResult r = api.send(HttpMethod.GET, "/api/tasks/" + id, null, null, MediaType.APPLICATION_XML);

        // WART: 406 is reached only by accident: the catch-all @ExceptionHandler(Exception) intercepts the
        // HttpMediaTypeNotAcceptableException, fails to write its JSON body, and Spring's fallback answers 406
        // with no body, so the client gets no ErrorResponse.
        assertThat(r.status()).as("body=%s headers=%s", r.body(), r.headers()).isEqualTo(406);
        assertThat(r.body()).isEmpty();
    }
}
