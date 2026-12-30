package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.invocation.InvocationOnMock;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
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

	@Autowired
	private DataSource dataSource;

	@MockitoSpyBean
	private AppointmentRepository appointments;

	private TransactionTemplate independent;

	private Integer vetId;

	private Integer typeId;

	private Integer petId;

	private Integer scheduleId;

	private ExecutorService concurrentExecutor;

	private enum FailureKind {

		BUSINESS_CONFLICT, BOOKING_UNIQUE_CONFLICT, DEADLOCK, LOCK_WAIT_TIMEOUT, TEST_TIMEOUT, OTHER

	}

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
		// 这里执行 JDBC 查询，再用 assertThat 检查查询结果其中 independent 是 TransactionTemplate，已经配置为
		// REQUIRES_NEW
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
		if (concurrentExecutor != null && !concurrentExecutor.isTerminated()) {
			throw new IllegalStateException("Workers still running; fixture retained: vet=" + vetId + ", type=" + typeId
					+ ", pet=" + petId + ", schedule=" + scheduleId);
		}
		if (independent == null) {
			return;
		}
		independent.executeWithoutResult(status -> {
			if (scheduleId != null && petId != null) {
				jdbc.update("delete from appointments where schedule_id=? and pet_id=?", scheduleId, petId);
			}
			if (scheduleId != null && vetId != null) {
				// This fresh random fixture vet owns all schedules made by these
				// experiments.
				jdbc.update("delete from schedules where vet_id=?", vetId);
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
				assertThat(jdbc.queryForObject("select count(*) from schedules where vet_id=?", Integer.class, vetId))
					.isZero();
				assertThat(jdbc.queryForObject("select count(*) from vets where id=?", Integer.class, vetId)).isZero();
			}
		});
		System.out.println("Day5 appointment cleanup: all fixture IDs absent");
	}

	@Test
	void twoThreadCompeteForOneSchedule() throws Exception {
		int threadCount = 2;
		HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
		assertThat(pool.getMaximumPoolSize()).as("Pool must support every worker transaction")
			.isGreaterThanOrEqualTo(threadCount);
		independent.executeWithoutResult(status -> {
			System.out.printf("Day6 environment: mysql=%s, globalIsolation=%s, sessionIsolation=%s, poolMax=%d%n",
					jdbc.queryForObject("select version()", String.class),
					jdbc.queryForObject("select @@global.transaction_isolation", String.class),
					jdbc.queryForObject("select @@session.transaction_isolation", String.class),
					pool.getMaximumPoolSize());
		});

		concurrentExecutor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch ready = new CountDownLatch(threadCount);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> futures = new ArrayList<>();
		List<Future<Integer>> timedOutFutures = new ArrayList<>();
		List<Integer> results = new ArrayList<>();
		List<Throwable> failures = new ArrayList<>();
		long startedAt = System.nanoTime();

		try {
			for (int i = 0; i < threadCount; i++) {
				Callable<Integer> task = () -> {
					ready.countDown();
					// A true return means the start signal arrived; false means timeout.
					if (!start.await(15, TimeUnit.SECONDS)) {
						throw new TimeoutException("Timed out waiting for start signal");
					}
					// Each worker enters the real Spring Service transaction proxy.
					return service.createAppointment(petId, scheduleId).getId();
				};
				futures.add(concurrentExecutor.submit(task));
			}
			assertThat(ready.await(5, TimeUnit.SECONDS)).as("All workers reached the start gate").isTrue();
			start.countDown();

			// Submit every task before waiting; keep collecting after a worker failure.
			for (Future<Integer> future : futures) {
				try {
					results.add(future.get(15, TimeUnit.SECONDS));
				}
				catch (ExecutionException ex) {
					failures.add(ex.getCause());
				}
				catch (TimeoutException ex) {
					// The worker may still run: this is a test failure, never a booking
					// conflict.
					failures.add(ex);
					timedOutFutures.add(future);
				}
			}
		}
		finally {
			start.countDown();
			concurrentExecutor.shutdownNow();
			assertThat(concurrentExecutor.awaitTermination(10, TimeUnit.SECONDS))
				.as("Workers must terminate before final queries or fixture cleanup")
				.isTrue();
		}

		// A get timeout is not the worker's final outcome. Recover it after termination.
		for (Future<Integer> future : timedOutFutures) {
			assertThat(future.isDone()).as("Timed-out worker must have finished").isTrue();
			try {
				results.add(future.get());
			}
			catch (ExecutionException ex) {
				failures.add(ex.getCause());
			}
		}

		int businessConflicts = 0;
		int uniqueConflicts = 0;
		List<Throwable> unexpected = new ArrayList<>();
		for (Throwable failure : failures) {
			FailureKind kind = classifyFailure(failure);
			System.out.printf("Day6 worker failure: kind=%s, exception=%s%n", kind, failure.getClass().getName());
			switch (kind) {
				case BUSINESS_CONFLICT -> businessConflicts++;
				case BOOKING_UNIQUE_CONFLICT -> uniqueConflicts++;
				default -> {
					unexpected.add(failure);
					failure.printStackTrace(System.out);
				}
			}
		}

		// Always query after all workers terminate, even when there were no successes.
		int bookedCount = independent.execute(status -> jdbc.queryForObject(
				"select count(*) from appointments where schedule_id=? and status='BOOKED'", Integer.class,
				scheduleId));
		System.out.printf(
				"Day6 booking: threads=%d, success=%d, businessConflict=%d, uniqueConflict=%d, unexpected=%d, BOOKED=%d, elapsedMs=%d%n",
				threadCount, results.size(), businessConflicts, uniqueConflicts, unexpected.size(), bookedCount,
				TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
		assertThat(bookedCount).as("Exactly one committed BOOKED appointment").isEqualTo(1);
		assertThat(unexpected).as("No deadlock, lock wait timeout, test timeout or unknown failure").isEmpty();
		assertThat(results).hasSize(1);
		assertThat(businessConflicts + uniqueConflicts).isEqualTo(threadCount - 1);
		assertCommittedBooking(results.get(0));
	}

	@Test
	void uniqueIndexProtectsBookingAfterBothRealPrechecksReturnFalse() throws Exception {
		CountDownLatch checked = new CountDownLatch(2);
		CountDownLatch insert = new CountDownLatch(1);
		Queue<PrecheckObservation> observations = new ConcurrentLinkedQueue<>();
		doAnswer(invocation -> observeRealPrecheck(invocation, checked, insert, observations)).when(appointments)
			.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED);

		RaceOutcome outcome = runTwoAfterRealPrechecks(() -> service.createAppointment(petId, scheduleId).getId(),
				() -> service.createAppointment(petId, scheduleId).getId(), checked, insert, observations);
		int booked = independent.execute(status -> jdbc.queryForObject(
				"select count(*) from appointments where schedule_id=? and status='BOOKED'", Integer.class,
				scheduleId));
		System.out.printf("Day6 deterministic booking: success=%d, failureKinds=%s, BOOKED=%d%n", outcome.ids().size(),
				outcome.failures().stream().map(this::classifyFailure).toList(), booked);
		assertThat(booked).isEqualTo(1);
		assertThat(outcome.ids()).hasSize(1);
		assertThat(outcome.failures()).hasSize(1)
			.allSatisfy(failure -> assertThat(classifyFailure(failure)).isEqualTo(FailureKind.BOOKING_UNIQUE_CONFLICT));
		assertCommittedBooking(outcome.ids().get(0));
	}

	private record PrecheckObservation(long connectionId, boolean exists, boolean transactionActive) {
	}

	private record RaceOutcome(List<Integer> ids, List<Throwable> failures) {
	}

	private Object observeRealPrecheck(InvocationOnMock invocation, CountDownLatch checked, CountDownLatch insert,
			Queue<PrecheckObservation> observations) throws Throwable {
		// Crucial: execute the actual SQL and preserve its actual result.
		// Spring's interface Spy delegates to the original Spring Data proxy through its
		// default Answer.
		boolean exists = (Boolean) mockingDetails(invocation.getMock()).getMockCreationSettings()
			.getDefaultAnswer()
			.answer(invocation);
		observations.add(new PrecheckObservation(jdbc.queryForObject("select connection_id()", Long.class), exists,
				TransactionSynchronizationManager.isActualTransactionActive()));
		checked.countDown();
		if (!insert.await(15, TimeUnit.SECONDS)) {
			throw new TimeoutException("Real precheck completed, but insert gate was not released");
		}
		return exists;
	}

	private RaceOutcome runTwoAfterRealPrechecks(Callable<Integer> first, Callable<Integer> second,
			CountDownLatch checked, CountDownLatch insert, Queue<PrecheckObservation> observations) throws Exception {
		assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()).isGreaterThanOrEqualTo(2);
		concurrentExecutor = Executors.newFixedThreadPool(2);
		List<Future<Integer>> futures = new ArrayList<>();
		boolean bothChecked;
		try {
			futures.add(concurrentExecutor.submit(first));
			futures.add(concurrentExecutor.submit(second));
			bothChecked = checked.await(10, TimeUnit.SECONDS);
			System.out.printf("Day6 actual prechecks BEFORE INSERT: bothChecked=%s, observations=%s%n", bothChecked,
					observations);
		}
		finally {
			insert.countDown();
			concurrentExecutor.shutdown();
			if (!concurrentExecutor.awaitTermination(20, TimeUnit.SECONDS)) {
				concurrentExecutor.shutdownNow();
				assertThat(concurrentExecutor.awaitTermination(10, TimeUnit.SECONDS))
					.as("Workers must end before inspecting or cleaning fixtures")
					.isTrue();
			}
		}
		List<Integer> ids = new ArrayList<>();
		List<Throwable> failures = new ArrayList<>();
		for (Future<Integer> future : futures) {
			assertThat(future.isDone()).isTrue();
			try {
				ids.add(future.get());
			}
			catch (ExecutionException ex) {
				failures.add(ex.getCause());
				System.out.printf("Day6 race worker: kind=%s, exception=%s%n", classifyFailure(ex.getCause()),
						ex.getCause());
			}
		}
		assertThat(bothChecked).as("Both actual SQL queries completed before any insert was released").isTrue();
		assertThat(observations).hasSize(2).allSatisfy(observation -> {
			assertThat(observation.exists()).isFalse();
			assertThat(observation.transactionActive()).isTrue();
		});
		assertThat(observations.stream().map(PrecheckObservation::connectionId).distinct().count())
			.as("Two concurrent independent MySQL connections")
			.isEqualTo(2);
		return new RaceOutcome(ids, failures);
	}

	private FailureKind classifyFailure(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof BusinessConflictException) {
				return FailureKind.BUSINESS_CONFLICT;
			}
			if (cause instanceof ConstraintViolationException violation) {
				String index = violation.getConstraintName();
				boolean bookingIndex = "active_schedule_id".equals(index)
						|| "appointments.active_schedule_id".equals(index);
				if (violation.getErrorCode() == 1062 && bookingIndex) {
					return FailureKind.BOOKING_UNIQUE_CONFLICT;
				}
			}
			if (cause instanceof SQLException sql) {
				if (sql.getErrorCode() == 1213) {
					return FailureKind.DEADLOCK;
				}
				if (sql.getErrorCode() == 1205) {
					return FailureKind.LOCK_WAIT_TIMEOUT;
				}
			}
			if (cause instanceof TimeoutException) {
				return FailureKind.TEST_TIMEOUT;
			}
		}
		return FailureKind.OTHER;
	}

}
