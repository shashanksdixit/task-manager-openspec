package com.example.taskmanager.characterization;

import static com.example.taskmanager.characterization.ApiClient.LOCAL_DATE;
import static com.example.taskmanager.characterization.ApiClient.LOCAL_DATE_TIME;
import static com.example.taskmanager.characterization.ApiClient.TASK_FIELDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.taskmanager.characterization.ApiClient.HttpResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Characterization of SUCCESS responses of /api/tasks as they behave today.
 * Records current behaviour, including warts; does not define desired behaviour.
 */
@CharacterizationSpringBootTest
class TaskApiShapeCharacterizationTest {

    @LocalServerPort
    int port;

    ApiClient api;

    @BeforeEach
    void setUp() {
        api = new ApiClient(port);
    }

    private static void assertTaskShape(HttpResult r, int status) {
        assertThat(r.status()).as("status, body=%s", r.body()).isEqualTo(status);
        assertThat(r.contentType()).isEqualTo("application/json");
        assertThat(r.fieldNames()).containsExactlyInAnyOrder(TASK_FIELDS);
    }

    // S1
    @Test
    void postMinimalTitle_returns201_withEightFields_mediumTodoDefaults_nullDescriptionAndDueDate_noLocationHeader() {
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"S1 minimal\"}");

        assertTaskShape(r, 201);
        JsonNode b = r.json();
        assertThat(b.get("id").isIntegralNumber()).isTrue();
        assertThat(b.get("title").asText()).isEqualTo("S1 minimal");
        assertThat(b.get("description").isNull()).isTrue();
        assertThat(b.get("priority").asText()).isEqualTo("MEDIUM");
        assertThat(b.get("status").asText()).isEqualTo("TODO");
        assertThat(b.get("dueDate").isNull()).isTrue();
        assertThat(b.get("createdAt").asText()).matches(LOCAL_DATE_TIME);
        assertThat(b.get("updatedAt").asText()).isEqualTo(b.get("createdAt").asText());
        // WART: 201 Created without a Location header; clients cannot discover the new resource URI per HTTP semantics.
        assertThat(r.headers().getLocation()).isNull();
    }

    // S2
    @Test
    void postWithDueDate_serializesDueDateAsIsoDate_andTimestampsAsLocalDateTimeWithoutOffset() {
        String due = LocalDate.now().plusDays(10).toString();
        HttpResult r = api.postJson("/api/tasks", "{\"title\":\"S2 dates\",\"dueDate\":\"" + due + "\"}");

        assertTaskShape(r, 201);
        JsonNode b = r.json();
        assertThat(b.get("dueDate").asText()).isEqualTo(due).matches(LOCAL_DATE);
        // WART: createdAt/updatedAt carry no offset/zone; their meaning depends on the server's default time zone.
        assertThat(b.get("createdAt").asText()).matches(LOCAL_DATE_TIME);
        assertThat(b.get("updatedAt").asText()).matches(LOCAL_DATE_TIME);
        LocalDateTime.parse(b.get("createdAt").asText());
    }

    // S3
    @Test
    void postWithUnknownFieldsAndStatus_returns201_silentlyIgnoresThem_statusStaysTodo() {
        HttpResult r = api.postJson("/api/tasks",
                "{\"title\":\"S3 unknown\",\"status\":\"COMPLETE\",\"foo\":1,\"id\":987654321}");

        // WART: unknown/read-only fields (status, foo, id) are silently dropped instead of rejected; client typos go unnoticed.
        assertTaskShape(r, 201);
        JsonNode b = r.json();
        assertThat(b.get("status").asText()).isEqualTo("TODO");
        assertThat(b.get("id").asLong()).isNotEqualTo(987654321L);
        assertThat(b.has("foo")).isFalse();
    }

    // S4
    @Test
    void getById_returns200_withSameShapeAndValuesAsCreate() {
        String due = LocalDate.now().plusDays(3).toString();
        HttpResult created = api.postJson("/api/tasks",
                "{\"title\":\"S4 get\",\"description\":\"d\",\"priority\":\"HIGH\",\"dueDate\":\"" + due + "\"}");
        long id = created.json().get("id").asLong();

        HttpResult r = api.get("/api/tasks/" + id);

        assertTaskShape(r, 200);
        JsonNode b = r.json();
        JsonNode c = created.json();
        for (String f : new String[] {"id", "title", "description", "priority", "status", "dueDate"}) {
            assertThat(b.get(f)).as(f).isEqualTo(c.get(f));
        }
        assertThat(b.get("createdAt").asText()).matches(LOCAL_DATE_TIME);
        assertThat(b.get("updatedAt").asText()).matches(LOCAL_DATE_TIME);
    }

    // S4
    @Test
    void put_returns200_withSameShape_andReplacedValues() {
        long id = api.createTask("{\"title\":\"S4 put before\",\"priority\":\"LOW\"}");
        String due = LocalDate.now().plusDays(5).toString();

        HttpResult r = api.putJson("/api/tasks/" + id,
                "{\"title\":\"S4 put after\",\"description\":\"new d\",\"priority\":\"HIGH\",\"dueDate\":\"" + due + "\"}");

        assertTaskShape(r, 200);
        JsonNode b = r.json();
        assertThat(b.get("id").asLong()).isEqualTo(id);
        assertThat(b.get("title").asText()).isEqualTo("S4 put after");
        assertThat(b.get("description").asText()).isEqualTo("new d");
        assertThat(b.get("priority").asText()).isEqualTo("HIGH");
        assertThat(b.get("status").asText()).isEqualTo("TODO");
        assertThat(b.get("dueDate").asText()).isEqualTo(due);
    }

    // S4
    @Test
    void patchStatus_returns200_withSameShape_andNewStatus() {
        long id = api.createTask("{\"title\":\"S4 patch\"}");

        HttpResult r = api.patchJson("/api/tasks/" + id + "/status", "{\"status\":\"IN_PROGRESS\"}");

        assertTaskShape(r, 200);
        JsonNode b = r.json();
        assertThat(b.get("id").asLong()).isEqualTo(id);
        assertThat(b.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(b.get("title").asText()).isEqualTo("S4 patch");
    }

    // S4
    @Test
    void delete_returns204_withEmptyBody() {
        long id = api.createTask("{\"title\":\"S4 delete\"}");

        HttpResult r = api.delete("/api/tasks/" + id);

        assertThat(r.status()).isEqualTo(204);
        assertThat(r.body()).isEmpty();
        assertThat(r.contentType()).isNull();
        assertThat(api.get("/api/tasks/" + id).status()).isEqualTo(404);
    }

    // S4 extra
    @Test
    void putAndPatch_responseUpdatedAt_isNotRefreshed_untilLaterGet() throws InterruptedException {
        long id = api.createTask("{\"title\":\"S4 updatedAt\"}");
        LocalDateTime before = LocalDateTime.parse(api.get("/api/tasks/" + id).json().get("updatedAt").asText());
        Thread.sleep(50);

        HttpResult put = api.putJson("/api/tasks/" + id, "{\"title\":\"S4 updatedAt changed\"}");
        // WART: TaskService maps the DTO before @PreUpdate runs at flush, so the PUT response reports the stale updatedAt.
        assertThat(LocalDateTime.parse(put.json().get("updatedAt").asText())).isEqualTo(before);
        LocalDateTime afterPut = LocalDateTime.parse(api.get("/api/tasks/" + id).json().get("updatedAt").asText());
        assertThat(afterPut).isAfter(before);
        Thread.sleep(50);

        HttpResult patch = api.patchJson("/api/tasks/" + id + "/status", "{\"status\":\"COMPLETE\"}");
        // WART: same for PATCH /status — the response updatedAt is the pre-change value.
        assertThat(LocalDateTime.parse(patch.json().get("updatedAt").asText())).isEqualTo(afterPut);
        LocalDateTime afterPatch = LocalDateTime.parse(api.get("/api/tasks/" + id).json().get("updatedAt").asText());
        assertThat(afterPatch).isAfter(afterPut);
    }
}
