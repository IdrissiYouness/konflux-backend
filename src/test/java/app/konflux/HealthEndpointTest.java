package app.konflux;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "management.endpoint.health.show-details=never")
class HealthEndpointTest {
    @Autowired JdbcTemplate jdbcTemplate;

    @Test
    void migrationCreatesCoreTablesAndPostgresUuidV7Works() {
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('public.group_plans') IS NOT NULL", Boolean.class))
                .isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT uuid_extract_version(uuidv7())", Integer.class))
                .isEqualTo(7);
    }
}
