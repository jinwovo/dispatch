package com.portfolio.dispatch;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@TestPropertySource(properties = {"dispatch.seed.enabled=false", "dispatch.routing.enabled=false"})
class DispatchApplicationTests {

	@Test
	void contextLoads() {
	}

}
