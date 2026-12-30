package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetType;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full Spring context and MockMvc with real MySQL. Fixtures are committed before requests
 * and removed in independent transactions afterwards; no enclosing test transaction. This
 * exercises the request chain, not a network server or concurrent requests.
 */
@SpringBootTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none",
		"spring.jpa.open-in-view=false", "spring.docker.compose.enabled=false",
		"petclinic.testcontainers.enabled=false" })
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.mapping", matches = "true")
@Import(AppointmentApiMySqlTests.TimeConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AppointmentApiMySqlTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class TimeConfiguration {

		@Bean
		@Primary
		Clock fixedClock() {
			return Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));
		}

	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate independent;

	@MockitoSpyBean
	private AppointmentRepository appointments;

	private final LocalDateTime now = LocalDateTime.of(2030, 1, 2, 10, 0);

	private final List<Integer> vetIds = new ArrayList<>();

	private final List<Integer> petIds = new ArrayList<>();

	private final List<Integer> typeIds = new ArrayList<>();

	private final List<Integer> scheduleIds = new ArrayList<>();

	private final List<Integer> appointmentIds = new ArrayList<>();

	private Vet vet;

	private Pet pet;

	@BeforeAll
	void requireActualMySql() {
		assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("8.4.");
	}

	@BeforeEach
	void createIsolatedFixtures() {
		independent = new TransactionTemplate(transactionManager);
		independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		independent.executeWithoutResult(status -> {
			vet = new Vet();
			vet.setFirstName("Day4ApiFixture");
			vet.setLastName("Test");
			entityManager.persist(vet);
			vetIds.add(vet.getId());
			PetType type = new PetType();
			type.setName("day4-api-fixture");
			entityManager.persist(type);
			typeIds.add(type.getId());
			pet = new Pet();
			pet.setName("Day4ApiFixture");
			pet.setBirthDate(LocalDate.of(2020, 1, 1));
			pet.setType(type);
			entityManager.persist(pet);
			petIds.add(pet.getId());
			entityManager.flush();
		});
	}

	@Test
	void shouldCreateQueryCancelAndRebookWithHistory() throws Exception {
		mvc.perform(get("/api/vets/{id}/schedules", vet.getId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(0));
		int scheduleId = createSchedule(now.plusHours(1));
		int originalId = createAppointment(scheduleId);
		mvc.perform(get("/api/appointments/{id}", originalId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("BOOKED"));
		mvc.perform(get("/api/vets/{id}/schedules", vet.getId()).param("availableOnly", "true"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(0));
		mvc.perform(post("/api/appointments/{id}/cancel", originalId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CANCELLED"));
		mvc.perform(get("/api/vets/{id}/schedules", vet.getId()).param("availableOnly", "true"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1));
		int replacementId = createAppointment(scheduleId);
		assertThat(replacementId).isNotEqualTo(originalId);
		mvc.perform(get("/api/appointments/{id}", originalId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CANCELLED"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(bookingBody(scheduleId)))
			.andExpect(status().isConflict());
	}

	@Test
	void shouldRejectDuplicateAndOverlappingSchedulesThroughApi() throws Exception {
		createSchedule(now.plusHours(1));
		for (LocalDateTime start : new LocalDateTime[] { now.plusHours(1), now.plusMinutes(90) }) {
			mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(scheduleBody(start)))
				.andExpect(status().isConflict());
		}
		assertThat(jdbc.queryForObject("select count(*) from schedules where vet_id=?", Integer.class, vet.getId()))
			.isEqualTo(1);
	}

	@Test
	void shouldRejectBookingAndCancellationAtStart() throws Exception {
		int scheduleId = createSchedule(now.plusHours(1));
		int appointmentId = createAppointment(scheduleId);
		independent.executeWithoutResult(status -> {
			Schedule schedule = entityManager.find(Schedule.class, scheduleId);
			schedule.setStartTime(now);
			entityManager.flush();
		});
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(bookingBody(scheduleId)))
			.andExpect(status().isConflict());
		mvc.perform(post("/api/appointments/{id}/cancel", appointmentId)).andExpect(status().isConflict());
	}

	@Test
	void shouldCompleteAtEndAndRejectTerminalTransitions() throws Exception {
		int scheduleId = createSchedule(now.plusHours(1));
		int appointmentId = createAppointment(scheduleId);
		mvc.perform(post("/api/appointments/{id}/complete", appointmentId)).andExpect(status().isConflict());
		independent.executeWithoutResult(status -> {
			Schedule schedule = entityManager.find(Schedule.class, scheduleId);
			schedule.setStartTime(now.minusHours(1));
			schedule.setEndTime(now);
			entityManager.flush();
		});
		mvc.perform(post("/api/appointments/{id}/complete", appointmentId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("COMPLETED"));
		assertThat(jdbc.queryForObject("select active_schedule_id from appointments where id=?", Integer.class,
				appointmentId))
			.isNull();
		mvc.perform(post("/api/appointments/{id}/complete", appointmentId)).andExpect(status().isConflict());
		mvc.perform(post("/api/appointments/{id}/cancel", appointmentId)).andExpect(status().isConflict());
	}

	@Test
	void shouldReturnNotFoundForMissingResources() throws Exception {
		int scheduleId = createSchedule(now.plusHours(1));
		mvc.perform(get("/api/vets/2147483647/schedules")).andExpect(status().isNotFound());
		mvc.perform(get("/api/appointments/2147483647")).andExpect(status().isNotFound());
		for (String action : new String[] { "cancel", "complete" }) {
			mvc.perform(post("/api/appointments/2147483647/" + action)).andExpect(status().isNotFound());
		}
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON)
			.content("{\"petId\":2147483647,\"scheduleId\":" + scheduleId + "}")).andExpect(status().isNotFound());
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(bookingBody(2147483647)))
			.andExpect(status().isNotFound());
	}

	@Test
	void shouldRejectInvalidRequestsWithoutWritingSchedules() throws Exception {
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest());
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(scheduleBody(now)))
			.andExpect(status().isBadRequest());
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest());
		assertThat(jdbc.queryForObject("select count(*) from schedules where vet_id=?", Integer.class, vet.getId()))
			.isZero();
	}

	@Test
	void shouldMapActualUniqueIndexViolationToConflictWhenPrecheckIsBypassed() throws Exception {
		int scheduleId = createSchedule(now.plusHours(1));
		createAppointment(scheduleId);
		// Force a missed precheck to exercise the real DB fallback. This is not
		// concurrency.
		doReturn(false).when(appointments).existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED);
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(bookingBody(scheduleId)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("排班已被预约"));
		// The failed request's transaction is over before the handler returns 409.
	}

	@AfterEach
	void removeOnlyRecordedFixtures() {
		if (independent == null)
			return;
		independent.executeWithoutResult(status -> {
			for (int id : vetIds) {
				jdbc.update("delete from appointments where schedule_id in (select id from schedules where vet_id=?)",
						id);
				jdbc.update("delete from schedules where vet_id=?", id);
			}
			for (int id : petIds)
				jdbc.update("delete from pets where id=?", id);
			for (int id : typeIds)
				jdbc.update("delete from types where id=?", id);
			for (int id : vetIds)
				jdbc.update("delete from vets where id=?", id);
		});
	}

	@AfterAll
	void verifyAllRecordedFixtureIdsWereRemoved() {
		for (Integer id : appointmentIds) {
			assertThat(jdbc.queryForObject("select count(*) from appointments where id=?", Integer.class, id)).isZero();
		}
		for (Integer id : scheduleIds) {
			assertThat(jdbc.queryForObject("select count(*) from schedules where id=?", Integer.class, id)).isZero();
		}
		for (Integer id : petIds) {
			assertThat(jdbc.queryForObject("select count(*) from pets where id=?", Integer.class, id)).isZero();
		}
		for (Integer id : typeIds) {
			assertThat(jdbc.queryForObject("select count(*) from types where id=?", Integer.class, id)).isZero();
		}
		for (Integer id : vetIds) {
			assertThat(jdbc.queryForObject("select count(*) from vets where id=?", Integer.class, id)).isZero();
		}
	}

	private int createSchedule(LocalDateTime start) throws Exception {
		String body = mvc
			.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(scheduleBody(start)))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		int id = ((Number) JsonPath.read(body, "$.id")).intValue();
		scheduleIds.add(id);
		return id;
	}

	private int createAppointment(int scheduleId) throws Exception {
		String body = mvc
			.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(bookingBody(scheduleId)))
			.andExpect(status().isCreated())
			.andReturn()
			.getResponse()
			.getContentAsString();
		int id = ((Number) JsonPath.read(body, "$.id")).intValue();
		appointmentIds.add(id);
		return id;
	}

	private String scheduleBody(LocalDateTime start) {
		return "{\"vetId\":%d,\"startTime\":\"%s\",\"endTime\":\"%s\"}".formatted(vet.getId(), start,
				start.plusHours(1));
	}

	private String bookingBody(int scheduleId) {
		return "{\"petId\":%d,\"scheduleId\":%d}".formatted(pet.getId(), scheduleId);
	}

}
