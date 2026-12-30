package org.springframework.samples.petclinic.vet.experiment;

import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.docker.compose.enabled=false", "petclinic.testcontainers.enabled=false", "database=h2",
				"spring.datasource.url=jdbc:h2:mem:day8_isolated;DB_CLOSE_DELAY=-1", "spring.sql.init.mode=always",
				"spring.jpa.hibernate.ddl-auto=none", "spring.jpa.properties.hibernate.generate_statistics=true",
				"spring.jpa.properties.hibernate.cache.use_second_level_cache=false" })
class VetPublicProfileH2IntegrationTests extends VetPublicProfileIntegrationTests {

}
