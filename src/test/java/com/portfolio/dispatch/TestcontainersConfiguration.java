package com.portfolio.dispatch;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		// PostGIS image so CREATE EXTENSION postgis works in integration tests too.
		// NB: Boot 4.1's org.testcontainers.postgresql.PostgreSQLContainer is non-generic.
		return new PostgreSQLContainer(
				DockerImageName.parse("postgis/postgis:16-3.4")
						.asCompatibleSubstituteFor("postgres"));
	}

}
