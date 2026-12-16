package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real MySQL Service integration tests with isolated fixtures and default test rollback.
 * No schema initialization, committed fixtures, or concurrency tests.
 */
@DataJpaTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none" })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.mapping", matches = "true")
@Import({ ScheduleService.class, ScheduleServiceMySqlTests.TimeConfiguration.class })
class ScheduleServiceMySqlTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class TimeConfiguration {

		@Bean
		Clock fixedClock() {
			return Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));
		}

	}

	@Autowired
	private ScheduleService service;

	@Autowired
	private ScheduleRepository schedules;

	@Autowired
	private EntityManager entityManager;

	private final LocalDateTime start = LocalDateTime.of(2030, 1, 2, 11, 0);

	@Test
	void shouldPersistScheduleAndAllowAdjacentSchedule() {
		Vet vet = persistVet();
		Schedule first = service.createSchedule(vet.getId(), start, start.plusHours(1));
		Schedule adjacent = service.createSchedule(vet.getId(), start.plusHours(1), start.plusHours(2));
		entityManager.flush();
		entityManager.clear();
		Schedule reloaded = schedules.findById(first.getId()).orElseThrow();
		assertThat(reloaded.getVet().getId()).isEqualTo(vet.getId());
		assertThat(reloaded.getStartTime()).isEqualTo(start);
		assertThat(reloaded.getEndTime()).isEqualTo(start.plusHours(1));
		assertThat(schedules.findById(adjacent.getId())).isPresent();
		assertThat(schedules.findByVet_Id(vet.getId())).hasSize(2);
	}

	@Test
	void shouldRejectDuplicateThroughBusinessRule() {
		Vet vet = persistVet();
		service.createSchedule(vet.getId(), start, start.plusHours(1));
		assertThatThrownBy(() -> service.createSchedule(vet.getId(), start, start.plusHours(1)))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(schedules.findByVet_Id(vet.getId())).hasSize(1);
	}

	@Test
	void shouldRejectPartialOverlapThroughBusinessRule() {
		Vet vet = persistVet();
		service.createSchedule(vet.getId(), start, start.plusHours(1));
		assertThatThrownBy(() -> service.createSchedule(vet.getId(), start.plusMinutes(30), start.plusMinutes(90)))
			.isInstanceOf(BusinessConflictException.class);
		assertThat(schedules.findByVet_Id(vet.getId())).hasSize(1);
	}

	@Test
	void shouldRejectMissingVet() {
		assertThatThrownBy(() -> service.createSchedule(-1, start, start.plusHours(1)))
			.isInstanceOf(ResourceNotFoundException.class);
	}

	@Test
	void shouldLookupAllOrOnlyFutureSchedulesAndReturnEmptyForExistingVet() {
		Vet vet = persistVet();
		assertThat(service.findSchedules(vet.getId(), false)).isEmpty();
		assertThat(service.findSchedules(vet.getId(), true)).isEmpty();
		Schedule future = service.createSchedule(vet.getId(), start, start.plusHours(1));
		Schedule past = new Schedule();
		past.setVet(vet);
		past.setStartTime(start.minusHours(3));
		past.setEndTime(start.minusHours(2));
		entityManager.persist(past);
		entityManager.flush();
		entityManager.clear();
		assertThat(service.findSchedules(vet.getId(), false)).extracting(Schedule::getId)
			.containsExactlyInAnyOrder(future.getId(), past.getId());
		assertThat(service.findSchedules(vet.getId(), true)).extracting(Schedule::getId)
			.containsExactly(future.getId());
	}

	private Vet persistVet() {
		Vet vet = new Vet();
		vet.setFirstName("Service");
		vet.setLastName("Fixture");
		entityManager.persist(vet);
		return vet;
	}

}
