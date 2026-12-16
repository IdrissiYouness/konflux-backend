package app.konflux;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "management.endpoint.health.show-details=never")
class HealthEndpointTest {
    @Test
    void applicationStarts() {
        // A successful Spring test-context startup verifies the configured PostgreSQL connection.
    }
}
