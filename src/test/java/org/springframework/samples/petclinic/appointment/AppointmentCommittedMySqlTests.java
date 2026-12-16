package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Service commit and database constraint checks without an enclosing test transaction.
 */
@SpringBootTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none",
		"spring.jpa.open-in-view=false", "spring.docker.compose.enabled=false",
		"petclinic.testcontainers.enabled=false" })
@AutoConfigureMockMvc
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
@Import(AppointmentCommittedMySqlTests.TimeConfiguration.class)
class AppointmentCommittedMySqlTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class TimeConfiguration {

		@Bean
		@Primary
		Clock fixedClock() {
			return Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));
		}

	}

	@Autowired
	private AppointmentService service;

	@Autowired
	private EntityManager entities;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private MockMvc mvc;

	@MockitoSpyBean
	private AppointmentRepository appointments;

	private TransactionTemplate independent;

	private Integer vetId;

	private Integer typeId;

	private Integer petId;

	private Integer scheduleId;

	@BeforeEach
	void setUp() {
		// 查当前线程在测试准备开始时没有活动事务
		assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
		assertThat(AopUtils.isAopProxy(service)).isTrue();
		assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("8.4.");
		independent = new TransactionTemplate(transactionManager);
		independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		String marker = "D5" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
		independent.executeWithoutResult(status -> {
			Vet vet = new Vet();
			vet.setFirstName(marker);
			vet.setLastName("TxCommit");
			entities.persist(vet);
			vetId = vet.getId();
			PetType type = new PetType();
			type.setName(marker);
			entities.persist(type);
			typeId = type.getId();
			Pet pet = new Pet();
			pet.setName(marker);
			pet.setBirthDate(LocalDate.of(2020, 1, 1));
			pet.setType(type);
			entities.persist(pet);
			petId = pet.getId();
			Schedule schedule = new Schedule();
			schedule.setVet(vet);
			schedule.setStartTime(LocalDateTime.of(2030, 1, 2, 11, 0));
			schedule.setEndTime(LocalDateTime.of(2030, 1, 2, 12, 0));
			entities.persist(schedule);
			scheduleId = schedule.getId();
		});
	}

	@Test
	void serviceReturnMeansAppointmentWasCommitted() {
		Appointment created = service.createAppointment(petId, scheduleId);
		assertCommittedBooking(created.getId());
	}

	@Test
	void duplicateIndexFailureReturnsConflictAndPreservesCommittedBooking() throws Exception {
		Appointment created = service.createAppointment(petId, scheduleId);
		assertCommittedBooking(created.getId());
		// Force only this precheck to miss; the real MySQL unique index rejects the
		// insert.
		// 让 Repository 的预检查暂时返回 false，来验证MySQL中active_schedule_id 唯一索引是否起效
		doReturn(false).when(appointments).existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED);
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON)
			.content("{\"petId\":" + petId + ",\"scheduleId\":" + scheduleId + "}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("排班已被预约"));
		assertCommittedBooking(created.getId());
	}

	private void assertCommittedBooking(Integer appointmentId) {
		 // 这里执行 JDBC 查询，再用 assertThat 检查查询结果其中 independent 是 TransactionTemplate，已经配置为 REQUIRES_NEW
		independent.executeWithoutResult(status -> {
			assertThat(jdbc.queryForObject("select count(*) from appointments where schedule_id=?", Integer.class,
					scheduleId))
				.isEqualTo(1);
			assertThat(jdbc.queryForObject("select status from appointments where id=? and pet_id=? and schedule_id=?",
					String.class, appointmentId, petId, scheduleId))
				.isEqualTo("BOOKED");
			assertThat(jdbc.queryForObject("select active_schedule_id from appointments where id=?", Integer.class,
					appointmentId))
				.isEqualTo(scheduleId);
		});
		System.out.println("Day5 appointment independent query: one original BOOKED record");
	}

	@AfterEach
	void cleanup() {
		if (independent == null) {
			return;
		}
		independent.executeWithoutResult(status -> {
			if (scheduleId != null && petId != null) {
				jdbc.update("delete from appointments where schedule_id=? and pet_id=?", scheduleId, petId);
			}
			if (scheduleId != null && vetId != null) {
				jdbc.update("delete from schedules where id=? and vet_id=?", scheduleId, vetId);
			}
			if (petId != null && typeId != null) {
				jdbc.update("delete from pets where id=? and type_id=?", petId, typeId);
			}
			if (typeId != null) {
				jdbc.update("delete from types where id=?", typeId);
			}
			if (vetId != null) {
				jdbc.update("delete from vets where id=? and last_name=?", vetId, "TxCommit");
			}
		});
		independent.executeWithoutResult(status -> {
			if (scheduleId != null) {
				assertThat(jdbc.queryForObject("select count(*) from appointments where schedule_id=?", Integer.class,
						scheduleId))
					.isZero();
				assertThat(jdbc.queryForObject("select count(*) from schedules where id=?", Integer.class, scheduleId))
					.isZero();
			}
			if (petId != null) {
				assertThat(jdbc.queryForObject("select count(*) from pets where id=?", Integer.class, petId)).isZero();
			}
			if (typeId != null) {
				assertThat(jdbc.queryForObject("select count(*) from types where id=?", Integer.class, typeId))
					.isZero();
			}
			if (vetId != null) {
				assertThat(jdbc.queryForObject("select count(*) from vets where id=?", Integer.class, vetId)).isZero();
			}
		});
		System.out.println("Day5 appointment cleanup: all fixture IDs absent");
	}

}
