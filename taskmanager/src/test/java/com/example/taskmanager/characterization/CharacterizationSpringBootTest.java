package com.example.taskmanager.characterization;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Single definition of the Spring test configuration shared by all characterization tests.
 * Because every characterization class uses exactly this annotation, they share one cached
 * Spring context, running on a real random port against its own in-memory H2 database
 * (so it never drops/re-seeds the "taskdb" used by the pre-existing integration tests).
 *
 * Deliberately NOT @Transactional: requests go over real HTTP and commit, so DB-level
 * (flush-time) validation is exercised exactly as in production.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Tag("characterization")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:characterization;DB_CLOSE_DELAY=-1",
                // springdoc is test-scoped; pin OpenAPI 3.0 output (2.10.x defaults to 3.1)
                "springdoc.api-docs.version=openapi_3_0"
        })
public @interface CharacterizationSpringBootTest {
}
