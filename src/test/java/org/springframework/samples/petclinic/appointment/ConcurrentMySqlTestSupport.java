package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real commits, isolated fixtures, bounded workers; deliberately no test @Transactional.
 */
@SpringBootTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none",
		"spring.jpa.open-in-view=false", "spring.docker.compose.enabled=false",
		"petclinic.testcontainers.enabled=false",
		"spring.datasource.hikari.connection-init-sql=SET SESSION innodb_lock_wait_timeout=5" })
@ActiveProfiles("mysql")
@Import(ConcurrentMySqlTestSupport.TimeConfiguration.class)
abstract class ConcurrentMySqlTestSupport {

	@TestConfiguration(proxyBeanMethods = false)
	static class TimeConfiguration {

		@Bean
		@Primary
		Clock fixedClock() {
			return Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneId.of("Asia/Hong_Kong"));
		}

	}

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	EntityManager entities;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	DataSource dataSource;

	@Autowired
	AppointmentService appointments;

	@Autowired
	ScheduleService schedules;

	TransactionTemplate independent;

	final List<Integer> vetIds = new ArrayList<>();

	final List<Integer> ownerIds = new ArrayList<>();

	final List<Integer> petIds = new ArrayList<>();

	Integer typeId;

	Integer bookingScheduleId;

	ExecutorService workers;

	final LocalDateTime start = LocalDateTime.of(2030, 1, 2, 13, 0);

	enum FailureKind {

		BUSINESS_CONFLICT, BOOKING_UNIQUE_CONFLICT, DEADLOCK, LOCK_WAIT_TIMEOUT, LOCK_NOT_AVAILABLE, TEST_TIMEOUT, OTHER

	}

	record Outcomes<T>(List<T> values, List<Throwable> failures) {
	}

	@BeforeEach
	void prepareCommittedFixtures() throws SQLException {
		assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
		assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()).isGreaterThanOrEqualTo(10);
		independent = new TransactionTemplate(transactionManager);
		independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		String marker = "D6" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
		independent.executeWithoutResult(status -> {
			typeId = insert("insert into types(name) values (?)", marker);
			for (int i = 0; i < 2; i++) {
				vetIds.add(insert("insert into vets(first_name,last_name) values (?,?)", marker + i, "D6Race"));
			}
			for (int i = 0; i < 10; i++) {
				int owner = insert("""
						insert into owners(first_name,last_name,address,city,telephone) values (?,?,?,?,?)
						""", marker + i, "D6Race", "Test Street", "Hong Kong", "1234567890");
				ownerIds.add(owner);
				petIds.add(insert("insert into pets(name,birth_date,type_id,owner_id) values (?,?,?,?)", marker + i,
						LocalDate.of(2020, 1, 1), typeId, owner));
			}
			bookingScheduleId = insertSchedule(vetIds.get(0), start.minusHours(2), start.minusHours(1));
			insertSchedule(vetIds.get(1), start.minusHours(2), start.minusHours(1));
		});
	}

	int insert(String sql, Object... args) {
		GeneratedKeyHolder key = new GeneratedKeyHolder();
		jdbc.update(connection -> {
			var statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
			for (int i = 0; i < args.length; i++) {
				statement.setObject(i + 1, args[i]);
			}
			return statement;
		}, key);
		return key.getKey().intValue();
	}

	int insertSchedule(int vet, LocalDateTime from, LocalDateTime to) {
		return insert("insert into schedules(vet_id,start_time,end_time) values (?,?,?)", vet, from, to);
	}

	void await(CountDownLatch latch, String description) throws InterruptedException {
		assertThat(latch.await(10, TimeUnit.SECONDS)).as(description).isTrue();
	}

	<T> Outcomes<T> race(String name, List<Callable<T>> tasks, Runnable coordinate, Runnable release) throws Exception {
		assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()).isGreaterThanOrEqualTo(tasks.size());
		workers = Executors.newFixedThreadPool(tasks.size());
		CountDownLatch ready = new CountDownLatch(tasks.size());
		CountDownLatch startGate = new CountDownLatch(1);
		List<Future<T>> futures = new ArrayList<>();
		long begin = System.nanoTime();
		boolean exceededWait = false;
		try {
			for (Callable<T> task : tasks) {
				futures.add(workers.submit(() -> {
					ready.countDown();
					if (!startGate.await(15, TimeUnit.SECONDS)) {
						throw new TimeoutException("Start gate timeout");
					}
					return task.call();
				}));
			}
			await(ready, "All workers are ready");
			startGate.countDown();
			coordinate.run();
		}
		finally {
			startGate.countDown();
			release.run();
			workers.shutdown();
			if (!workers.awaitTermination(20, TimeUnit.SECONDS)) {
				exceededWait = true;
				workers.shutdownNow();
				assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).as("Workers terminated before cleanup")
					.isTrue();
			}
		}
		List<T> values = new ArrayList<>();
		List<Throwable> failures = new ArrayList<>();
		if (exceededWait)
			failures.add(new TimeoutException("Workers exceeded completion deadline"));
		for (Future<T> future : futures) {
			assertThat(future.isDone()).isTrue();
			try {
				values.add(future.get(1, TimeUnit.SECONDS));
			}
			catch (ExecutionException ex) {
				failures.add(ex.getCause());
			}
		}
		Map<FailureKind, Integer> counts = new EnumMap<>(FailureKind.class);
		for (Throwable failure : failures) {
			FailureKind kind = classify(failure);
			counts.merge(kind, 1, Integer::sum);
			if (kind != FailureKind.BUSINESS_CONFLICT && kind != FailureKind.BOOKING_UNIQUE_CONFLICT) {
				failure.printStackTrace(System.out);
			}
		}
		System.out.printf("Day6 %s: threads=%d, success=%d, failures=%s, elapsedMs=%d%n", name, tasks.size(),
				values.size(), counts, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin));
		return new Outcomes<>(values, failures);
	}

	FailureKind classify(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof BusinessConflictException) {
				return FailureKind.BUSINESS_CONFLICT;
			}
			if (cause instanceof ConstraintViolationException violation && violation.getErrorCode() == 1062
					&& ("active_schedule_id".equals(violation.getConstraintName())
							|| "appointments.active_schedule_id".equals(violation.getConstraintName()))) {
				return FailureKind.BOOKING_UNIQUE_CONFLICT;
			}
			if (cause instanceof SQLException sql) {
				if (sql.getErrorCode() == 1213)
					return FailureKind.DEADLOCK;
				if (sql.getErrorCode() == 1205)
					return FailureKind.LOCK_WAIT_TIMEOUT;
				if (sql.getErrorCode() == 3572)
					return FailureKind.LOCK_NOT_AVAILABLE;
			}
			if (cause instanceof TimeoutException)
				return FailureKind.TEST_TIMEOUT;
		}
		return FailureKind.OTHER;
	}

	void assertBookingConflict(Throwable failure) {
		assertThat(classify(failure)).isIn(FailureKind.BUSINESS_CONFLICT, FailureKind.BOOKING_UNIQUE_CONFLICT);
	}

	int count(String sql, Object... args) {
		return independent.execute(status -> jdbc.queryForObject(sql, Integer.class, args));
	}

	@AfterEach
	void cleanOnlyCommittedFixtures() {
		if (workers != null && !workers.isTerminated()) {
			throw new IllegalStateException(
					"Workers still active; retained fixture vets=" + vetIds + ", pets=" + petIds);
		}
		if (independent == null)
			return;
		independent.executeWithoutResult(status -> {
			for (int vet : vetIds) {
				jdbc.update("delete from appointments where schedule_id in (select id from schedules where vet_id=?)",
						vet);
				jdbc.update("delete from schedules where vet_id=?", vet);
			}
			for (int pet : petIds)
				jdbc.update("delete from pets where id=? and type_id=?", pet, typeId);
			for (int owner : ownerIds)
				jdbc.update("delete from owners where id=? and last_name='D6Race'", owner);
			if (typeId != null)
				jdbc.update("delete from types where id=?", typeId);
			for (int vet : vetIds)
				jdbc.update("delete from vets where id=? and last_name='D6Race'", vet);
		});
		independent.executeWithoutResult(status -> {
			for (int vet : vetIds) {
				assertThat(jdbc.queryForObject("select count(*) from schedules where vet_id=?", Integer.class, vet))
					.isZero();
				assertThat(jdbc.queryForObject("select count(*) from vets where id=?", Integer.class, vet)).isZero();
			}
			for (int pet : petIds) {
				assertThat(jdbc.queryForObject("select count(*) from appointments where pet_id=?", Integer.class, pet))
					.isZero();
				assertThat(jdbc.queryForObject("select count(*) from pets where id=?", Integer.class, pet)).isZero();
			}
			for (int owner : ownerIds) {
				assertThat(jdbc.queryForObject("select count(*) from owners where id=?", Integer.class, owner))
					.isZero();
			}
			if (typeId != null)
				assertThat(jdbc.queryForObject("select count(*) from types where id=?", Integer.class, typeId))
					.isZero();
		});
		System.out.println("Day6 cleanup: all fixture appointments/schedules/pets/owners/types/vets absent");
	}

}
