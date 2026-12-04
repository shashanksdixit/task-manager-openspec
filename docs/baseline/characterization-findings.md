# Characterization findings — Task API baseline

Date: 2026-12-04 · Branch: `test/characterization-baseline` · Spring Boot 3.5.14 · JDK 21.0.13

These findings record what `/api/tasks` does **today**, including wrong behaviour. Nothing under
`taskmanager/src/main` was changed. The tests are pinned to current behaviour. When a WART is
fixed, its test is expected to fail and must be updated on purpose in the same change.

- Tests: `taskmanager/src/test/java/com/example/taskmanager/characterization/`
  - `TaskApiShapeCharacterizationTest` (8 tests, success responses)
  - `TaskApiErrorCharacterizationTest` (24 tests, error responses)
  - `CharacterizationSpringBootTest`: one meta-annotation that holds `@Tag("characterization")`,
    `@SpringBootTest(RANDOM_PORT)` and the isolated datasource `jdbc:h2:mem:characterization`, so both
    classes share one Spring context and never touch the `taskdb` used by the existing integration tests
  - `ApiClient`: real HTTP through `RestClient` + `JdkClientHttpRequestFactory` (HTTP/1.1). It never throws on 4xx/5xx
- The classes are deliberately not `@Transactional`: every request commits, so flush-time (DB-level)
  validation is exercised.
- Run only these tests: `./mvnw test -Dtest="*CharacterizationTest"` (32 tests; 3 consecutive runs green).

Paths in the evidence column are relative to `taskmanager/src/main/java/com/example/taskmanager/`.

## Expectation vs observed

| Case | Expectation | Observed status + key body facts | Result |
|---|---|---|---|
| S1 | 201; 8 fields; MEDIUM/TODO; description, dueDate null; no Location | 201, `application/json`, exactly the 8 keys; MEDIUM, TODO; description and dueDate `null`; `updatedAt == createdAt`; **no Location header** | Confirmed |
| S2 | dueDate `yyyy-MM-dd`; timestamps ISO local date-time without offset | dueDate e.g. `2026-12-14`; createdAt/updatedAt e.g. `2026-12-04T13:16:04.460390900` (up to 9 fraction digits, no offset) | Confirmed |
| S3 | 201; unknown fields ignored; status TODO | 201; `status:"COMPLETE"`, `foo:1`, client `id` silently ignored; status TODO; server-assigned id | Confirmed |
| S4 | GET/PUT/PATCH 200 same shape; DELETE 204 empty | GET/PUT/PATCH 200 with the same 8 keys and the values applied; DELETE 204, empty body, no Content-Type; a later GET returns 404 | Confirmed |
| S4 extra | updatedAt not refreshed in PUT/PATCH responses | The PUT response `updatedAt` equals the old stored value; a later GET shows a newer value. Same for PATCH | Confirmed |
| E1 | 404, "Task not found with id: 999999", messages null | Exactly that; `error:"Not Found"`; all 5 keys | Confirmed |
| E2 | 400, message null, `["Title is required"]` | Exactly that | Confirmed |
| E3 | 400, `["Due date must not be in the past"]` | Exactly that; message null | Confirmed |
| E4 | 400 "Title must not exceed 255 characters"; desc 2001 → 400 | Both 400; desc → `["Description must not exceed 2000 characters"]` | Confirmed |
| E5 | 400 with both messages, any order | 400, both messages | Confirmed |
| E6 | 500, leaks parser text | 500, `JSON parse error: Unexpected end-of-input within/between Object entries` | Confirmed |
| E7 | 500 | 500, ``JSON parse error: Cannot deserialize value of type `com.example.taskmanager.model.Priority` from String "URGENT"…`` | Confirmed |
| E8 | 500 | 500, `Content-Type 'text/plain;charset=UTF-8' is not supported` | Confirmed |
| E9 | 500 | 500, `Method parameter 'status': Failed to convert value of type 'java.lang.String' to required type 'com.example.taskmanager.model.Status'…` | Confirmed |
| E10 | 500 | 500, `Method parameter 'id': Failed to convert … 'java.lang.Long'; For input string: "abc"` | Confirmed |
| E11 | 400, `["must not be blank"]` | Exactly that; message null | Confirmed |
| E12 | 500 at flush, leaks validation text | 500, message exactly **`Could not commit JPA transaction`** (`TransactionSystemException`); no validation text; title unchanged | **Differs** (status matches, message does not) |
| E13 | 200, past date accepted | 200; the past dueDate is stored and a later GET returns it | Confirmed |
| E14 | 200, priority null | 200; priority null; description and dueDate also null (PUT is full replace); a later GET shows the same | Confirmed |
| E15 | 404 for PUT/PATCH/DELETE on a missing id; DELETE twice → 204 then 404 | All 404 with `Task not found with id: N`; 204 then 404 | Confirmed |
| E16 | `{}` → 400 `["must not be null"]`; `DONE` → 500 | 400 `["must not be null"]`; `DONE` → 500 ``JSON parse error: Cannot deserialize value of type `com.example.taskmanager.model.Status`…`` | Confirmed |
| E17 | 500 instead of 405 | 500, `Request method 'DELETE' is not supported` | Confirmed |
| E18 | 404 via NoResourceFound handler, static resource message | 404, `No static resource api/unknown.` | Confirmed |
| E19 | record whatever happens | **406, empty body**, reached through the failing catch-all handler (see Corrected inferences) | Recorded |

## WARTs

### S1: 201 Created without a Location header
- Test: `TaskApiShapeCharacterizationTest#postMinimalTitle_returns201_withEightFields_mediumTodoDefaults_nullDescriptionAndDueDate_noLocationHeader`
- Evidence: `controller/TaskController.java:61` uses `ResponseEntity.status(HttpStatus.CREATED).body(dto)` and sets no URI.
- Proposed change: return `ResponseEntity.created(uri("/api/tasks/{id}")).body(dto)`.

### S2: timestamps serialized without an offset or zone
- Test: `TaskApiShapeCharacterizationTest#postWithDueDate_serializesDueDateAsIsoDate_andTimestampsAsLocalDateTimeWithoutOffset`
- Evidence: `dto/TaskDto.java:15-16` and `model/Task.java:50,52` use `LocalDateTime`; `GlobalExceptionHandler.java:69` does the same for `timestamp`.
- Proposed change: use `Instant`/`OffsetDateTime` (UTC, `Z` suffix) for createdAt, updatedAt and the error timestamp.

### S3: unknown and read-only request fields silently ignored
- Test: `TaskApiShapeCharacterizationTest#postWithUnknownFieldsAndStatus_returns201_silentlyIgnoresThem_statusStaysTodo`
- Evidence: `dto/CreateTaskRequest.java:9` has no `status`/`id` component, and the Boot default `FAIL_ON_UNKNOWN_PROPERTIES=false` applies because `src/main/resources/application.properties` sets no `spring.jackson.*` property.
- Proposed change: set `spring.jackson.deserialization.fail-on-unknown-properties=true` and map the error to 400.

### S4 extra: PUT/PATCH responses report a stale updatedAt
- Test: `TaskApiShapeCharacterizationTest#putAndPatch_responseUpdatedAt_isNotRefreshed_untilLaterGet`
- Evidence: `service/TaskService.java:77-78` (update) and `:85` (changeStatus) map to the DTO before flush; `model/Task.java:62-63` sets `updatedAt` only in `@PreUpdate`, at commit.
- Proposed change: call `taskRepository.saveAndFlush(task)` (or set `updatedAt` explicitly) before `toDto`.

### E6: malformed JSON returns 500
- Test: `TaskApiErrorCharacterizationTest#postMalformedJson_returns500_andLeaksParserMessage`
- Evidence: `exception/GlobalExceptionHandler.java:57-65`. The catch-all `@ExceptionHandler(Exception.class)` maps `HttpMessageNotReadableException` to 500 and echoes `ex.getMessage()` (line 63).
- Proposed change: add a `HttpMessageNotReadableException` handler that returns 400 with a generic "Malformed request body".

### E7: unknown priority enum returns 500
- Test: `TaskApiErrorCharacterizationTest#postUnknownPriority_returns500_andLeaksEnumDeserializationMessage`
- Evidence: `dto/CreateTaskRequest.java:15` (`Priority` enum) together with `exception/GlobalExceptionHandler.java:57-63`.
- Proposed change: handle `HttpMessageNotReadableException`/`InvalidFormatException` as 400 and list the allowed values.

### E8: unsupported Content-Type returns 500
- Test: `TaskApiErrorCharacterizationTest#postTextPlain_returns500_andLeaksMediaTypeMessage`
- Evidence: `controller/TaskController.java:59` (`@RequestBody`, JSON only) together with `exception/GlobalExceptionHandler.java:57-63`.
- Proposed change: map `HttpMediaTypeNotSupportedException` to 415, for example by extending `ResponseEntityExceptionHandler`.

### E9: invalid status query parameter returns 500
- Test: `TaskApiErrorCharacterizationTest#listWithUnknownStatusFilter_returns500_andLeaksConversionMessage`
- Evidence: `controller/TaskController.java:41` (`@RequestParam Status status`) together with `exception/GlobalExceptionHandler.java:57-63`.
- Proposed change: map `MethodArgumentTypeMismatchException` to 400 with "Invalid value for parameter 'status'".

### E10: non-numeric path id returns 500
- Test: `TaskApiErrorCharacterizationTest#getNonNumericId_returns500_andLeaksTypeMismatchMessage`
- Evidence: `controller/TaskController.java:53` (`@PathVariable Long id`) together with `exception/GlobalExceptionHandler.java:57-63`.
- Proposed change: use the same `MethodArgumentTypeMismatchException` → 400 handler as E9.

### E11: PUT blank-title message differs from POST
- Test: `TaskApiErrorCharacterizationTest#putBlankTitle_returns400_withDefaultMustNotBeBlankMessage`
- Evidence: `dto/UpdateTaskRequest.java:8` has a bare `@NotBlank`, while `dto/CreateTaskRequest.java:10` has `@NotBlank(message = "Title is required")`.
- Proposed change: give `UpdateTaskRequest` the same constraint messages as `CreateTaskRequest`.

### E12: over-long title on PUT fails at commit with 500
- Test: `TaskApiErrorCharacterizationTest#putTitle300Chars_returns500_atCommit_withGenericCommitFailureMessage`
- Evidence: `dto/UpdateTaskRequest.java:8` has no `@Size`; `model/Task.java:36` (`@Size(max = 255)`) is enforced only by Hibernate Validator at flush, so the commit throws `TransactionSystemException`, which `exception/GlobalExceptionHandler.java:57-63` maps to 500.
- Proposed change: add `@Size(max = 255)` and `@Size(max = 2000)` to `UpdateTaskRequest` so the request gets a 400 before it reaches the DB.

### E13: PUT accepts a past dueDate
- Test: `TaskApiErrorCharacterizationTest#putPastDueDate_returns200_andAcceptsPastDate`
- Evidence: `dto/UpdateTaskRequest.java:11` has no `@FutureOrPresent`, unlike `dto/CreateTaskRequest.java:16`.
- Proposed change: decide the rule explicitly; if it applies to updates, add `@FutureOrPresent` to `UpdateTaskRequest.dueDate`.

### E14: PUT without priority stores null priority
- Test: `TaskApiErrorCharacterizationTest#putWithoutPriority_returns200_andPriorityBecomesNull`
- Evidence: `mapper/TaskMapper.java:20` (`updateEntity`, MapStruct default `SET_TO_NULL`); the MEDIUM default exists only on create at `service/TaskService.java:63`. Clearing description and dueDate is intended full-replace behaviour and is not a WART.
- Proposed change: make `priority` required on PUT (`@NotNull`), or default it to MEDIUM in `update`.

### E16a: PATCH `{}` gives a message without a field name
- Test: `TaskApiErrorCharacterizationTest#patchEmptyBody_returns400_withMustNotBeNull`
- Evidence: `dto/TaskStatusUpdateDto.java:7` has a bare `@NotNull`; `exception/GlobalExceptionHandler.java:33` keeps only `getDefaultMessage`, not the field.
- Proposed change: use `@NotNull(message = "Status is required")` and/or include the field name in `messages`.

### E16b: unknown status value returns 500
- Test: `TaskApiErrorCharacterizationTest#patchUnknownStatusDone_returns500_andLeaksEnumDeserializationMessage`
- Evidence: `dto/TaskStatusUpdateDto.java:7` (`Status` enum: TODO, IN_PROGRESS, COMPLETE) together with `exception/GlobalExceptionHandler.java:57-63`.
- Proposed change: use the same 400 handler as E7.

### E17: unsupported method returns 500 instead of 405
- Test: `TaskApiErrorCharacterizationTest#deleteOnCollection_returns500_insteadOf405`
- Evidence: `controller/TaskController.java:38,58` maps only GET/POST on `/api/tasks`; `exception/GlobalExceptionHandler.java:57-63` catches `HttpRequestMethodNotSupportedException`.
- Proposed change: map it to 405 with an `Allow` header, for example by extending `ResponseEntityExceptionHandler`.

### E18: unknown API path reported as a missing static resource
- Test: `TaskApiErrorCharacterizationTest#getUnknownApiPath_returns404_viaNoResourceFoundHandler_withStaticResourceMessage`
- Evidence: `config/WebConfig.java:13` maps the static resource handler to `/**`, which also covers `/api/**`; `exception/GlobalExceptionHandler.java:45-52` echoes `ex.getMessage()`.
- Proposed change: return a neutral "Resource not found" message and stop the static handler from serving `/api/**`.

### E19: Accept application/xml gives 406 by accident, with no body
- Test: `TaskApiErrorCharacterizationTest#getByIdWithAcceptXml_returns406_withEmptyBody`
- Evidence: `exception/GlobalExceptionHandler.java:57` catches `HttpMediaTypeNotAcceptableException`, then fails to write JSON (logged WARN "Failure in @ExceptionHandler"), and Spring's `DefaultHandlerExceptionResolver` falls back to 406.
- Proposed change: handle `HttpMediaTypeNotAcceptableException` explicitly as 406 and stop the catch-all from swallowing framework exceptions.

## Corrected inferences

| Case | Inferred | Observed |
|---|---|---|
| E12 | 500 at flush that leaks the Bean Validation text | 500 with the generic message **`Could not commit JPA transaction`**. The `ConstraintViolationException` is wrapped in Spring's `TransactionSystemException` at commit, and the handler echoes only the outer message, so no validation text reaches the client (the client also gets no hint about which field was wrong). |
| E19 | Unknown ("record whatever happens") | **406, empty body.** The status is reached by accident: the catch-all `@ExceptionHandler(Exception.class)` intercepts `HttpMediaTypeNotAcceptableException` and tries to write a 500 JSON `ErrorResponse`, which fails because the client accepts only XML. Spring's `DefaultHandlerExceptionResolver` then resolves the original exception to 406, and the `/error` dispatch writes no body. |

## Information leaks

All of these come from `exception/GlobalExceptionHandler.java:63` (`ex.getMessage()` in the catch-all).

| Case | Test | Leaked fragment |
|---|---|---|
| E6 | `postMalformedJson_returns500_andLeaksParserMessage` | `JSON parse error: Unexpected end-of-input within/between Object entries` (Jackson parser internals) |
| E7 | `postUnknownPriority_returns500_andLeaksEnumDeserializationMessage` | ``Cannot deserialize value of type `com.example.taskmanager.model.Priority` from String "URGENT"`` (fully qualified Java class) |
| E8 | `postTextPlain_returns500_andLeaksMediaTypeMessage` | `Content-Type 'text/plain;charset=UTF-8' is not supported` (framework message) |
| E9 | `listWithUnknownStatusFilter_returns500_andLeaksConversionMessage` | `Method parameter 'status': Failed to convert value of type 'java.lang.String' to required type 'com.example.taskmanager.model.Status'` (Java types and package names) |
| E10 | `getNonNumericId_returns500_andLeaksTypeMismatchMessage` | `Method parameter 'id': Failed to convert value of type 'java.lang.String' to required type 'java.lang.Long'; For input string: "abc"` |
| E16b | `patchUnknownStatusDone_returns500_andLeaksEnumDeserializationMessage` | ``Cannot deserialize value of type `com.example.taskmanager.model.Status` from String "DONE"`` (fully qualified Java class) |
