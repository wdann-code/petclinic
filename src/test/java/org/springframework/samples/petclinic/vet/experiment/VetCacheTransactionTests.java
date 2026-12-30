package org.springframework.samples.petclinic.vet.experiment;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(VetCacheTransactionTests.Config.class)
@ActiveProfiles("redis-experiment")
class VetCacheTransactionTests {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	PlatformTransactionManager manager;

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	StringRedisTemplate redis;

	@Test
	void commitInvalidatesAndRollbackDoesNot() {
		jdbc.execute("CREATE TABLE vet_day9 (id INT PRIMARY KEY, name VARCHAR(30))");
		try {
			jdbc.update("INSERT INTO vet_day9 VALUES (1, 'old')");
			TransactionTemplate tx = new TransactionTemplate(manager);
			reset(redis);
			tx.executeWithoutResult(status -> {
				jdbc.update("UPDATE vet_day9 SET name = 'new' WHERE id = 1");
				publisher.publishEvent(new VetProfileChanged(1));
				verifyNoInteractions(redis);
			});
			verify(redis).delete("petclinic:day8:vet:public:v1:1");
			assertThat(jdbc.queryForObject("SELECT name FROM vet_day9 WHERE id = 1", String.class)).isEqualTo("new");
			reset(redis);
			tx.executeWithoutResult(status -> {
				jdbc.update("UPDATE vet_day9 SET name = 'rolled back' WHERE id = 1");
				publisher.publishEvent(new VetProfileChanged(1));
				status.setRollbackOnly();
			});
			verifyNoInteractions(redis);
			assertThat(jdbc.queryForObject("SELECT name FROM vet_day9 WHERE id = 1", String.class)).isEqualTo("new");
		}
		finally {
			jdbc.execute("DROP TABLE vet_day9");
		}
	}

	@Test
	void failedInvalidationDoesNotUndoCommittedDatabaseChange() {
		jdbc.execute("CREATE TABLE vet_day9_failure (id INT PRIMARY KEY, name VARCHAR(30))");
		try {
			jdbc.update("INSERT INTO vet_day9_failure VALUES (1, 'old')");
			reset(redis);
			when(redis.delete("petclinic:day8:vet:public:v1:1"))
				.thenThrow(new DataAccessResourceFailureException("simulated Redis failure"));
			new TransactionTemplate(manager).executeWithoutResult(status -> {
				jdbc.update("UPDATE vet_day9_failure SET name = 'new' WHERE id = 1");
				publisher.publishEvent(new VetProfileChanged(1));
			});
			verify(redis).delete("petclinic:day8:vet:public:v1:1");
			assertThat(jdbc.queryForObject("SELECT name FROM vet_day9_failure WHERE id = 1", String.class))
				.isEqualTo("new");
		}
		finally {
			reset(redis);
			jdbc.execute("DROP TABLE vet_day9_failure");
		}
	}

	@Configuration
	@EnableTransactionManagement
	static class Config {

		@Bean
		DataSource dataSource() {
			return new DriverManagerDataSource("jdbc:h2:mem:day9_tx;DB_CLOSE_DELAY=-1", "sa", "");
		}

		@Bean
		JdbcTemplate jdbc(DataSource source) {
			return new JdbcTemplate(source);
		}

		@Bean
		PlatformTransactionManager transactionManager(DataSource source) {
			return new DataSourceTransactionManager(source);
		}

		@Bean
		StringRedisTemplate redis() {
			return mock(StringRedisTemplate.class);
		}

		@Bean
		VetPublicProfileCacheInvalidator invalidator(StringRedisTemplate redis) {
			return new VetPublicProfileCacheInvalidator(redis);
		}

	}

}
