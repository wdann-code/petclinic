package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * Same empty-range race under explicit worker isolation; no production isolation changes.
 */
@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
@Import(ScheduleIsolationMySqlTests.ProbeConfiguration.class)
class ScheduleIsolationMySqlTests extends ConcurrentMySqlTestSupport {

	@MockitoSpyBean
	ScheduleRepository scheduleRepository;

	@MockitoSpyBean
	VetRepository vets;

	@Autowired
	RequiredReadCommittedProbe probe;

	record Observation(long connectionId, int jdbcIsolation, String sessionIsolation) {
	}

	record ProbeResult(Observation observation, int scheduleId) {
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ProbeConfiguration {

		@Bean
		RequiredReadCommittedProbe requiredReadCommittedProbe(JdbcTemplate jdbc, ScheduleService schedules) {
			return new RequiredReadCommittedProbe(jdbc, schedules);
		}

	}

	// A separate Spring bean ensures the annotation is reached through an AOP proxy.
	static class RequiredReadCommittedProbe {

		private final JdbcTemplate jdbc;

		private final ScheduleService schedules;

		RequiredReadCommittedProbe(JdbcTemplate jdbc, ScheduleService schedules) {
			this.jdbc = jdbc;
			this.schedules = schedules;
		}

		@Transactional(propagation = Propagation.REQUIRED, isolation = Isolation.READ_COMMITTED)
		public ProbeResult create(int vet, LocalDateTime from, LocalDateTime to) {
			Observation observation = observe(jdbc);
			return new ProbeResult(observation, schedules.createSchedule(vet, from, to).getId());
		}

	}

	static Observation observe(JdbcTemplate jdbc) {
		assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
		return jdbc.execute((ConnectionCallback<Observation>) connection -> {
			try (var statement = connection.createStatement();
					var rows = statement.executeQuery("select connection_id(), @@session.transaction_isolation")) {
				assertThat(rows.next()).isTrue();
				return new Observation(rows.getLong(1), connection.getTransactionIsolation(), rows.getString(2));
			}
		});
	}

	@ParameterizedTest(name = "empty doctor ranges: {0}, round {1}")
	@CsvSource({ "REPEATABLE_READ,1", "READ_COMMITTED,1", "REPEATABLE_READ,2", "READ_COMMITTED,2", "REPEATABLE_READ,3",
			"READ_COMMITTED,3", "REPEATABLE_READ,4", "READ_COMMITTED,4", "REPEATABLE_READ,5", "READ_COMMITTED,5" })
	void emptyDoctorRangesAtExplicitIsolation(Isolation isolation, int round) throws Exception {
		// The common fixture initially includes an earlier schedule for each doctor.
		// Remove only those new doctors' schedules and commit before starting workers.
		independent.executeWithoutResult(status -> {
			for (int vet : vetIds)
				jdbc.update("delete from schedules where vet_id=?", vet);
		});
		TransactionTemplate attempt = new TransactionTemplate(transactionManager);
		attempt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		attempt.setIsolationLevel(isolation.value());
		CountDownLatch bothChecked = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		Map<Integer, Observation> observations = new ConcurrentHashMap<>();
		for (int vet : vetIds) {
			doAnswer(invocation -> {
				// Delegate to the real Spring Data query: never manufacture an empty
				// result.
				Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
					.getDefaultAnswer()
					.answer(invocation);
				assertThat((List<?>) result).isEmpty();
				Observation observed = observe(jdbc);
				observations.put(vet, observed);
				System.out.printf("Day7 WORKER isolation=%s round=%d vet=%d observation=%s emptyRead=true%n", isolation,
						round, vet, observed);
				assertThat(observed.jdbcIsolation()).isEqualTo(isolation.value());
				assertThat(observed.sessionIsolation()).isEqualTo(isolation.name().replace('_', '-'));
				bothChecked.countDown();
				await(release, "Both real empty current reads finished before INSERT");
				return result;
			}).when(scheduleRepository).findOverlappingIdsForUpdate(vet, start.plusHours(1), start);
		}
		Outcomes<Integer> outcome = race("Day7 empty ranges " + isolation + " round " + round, List.of(
				() -> attempt
					.execute(status -> schedules.createSchedule(vetIds.get(0), start, start.plusHours(1)).getId()),
				() -> attempt
					.execute(status -> schedules.createSchedule(vetIds.get(1), start, start.plusHours(1)).getId())),
				() -> {
					try {
						await(bothChecked, "Both workers reached the same empty-range barrier");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
		assertThat(observations).hasSize(2);
		assertThat(observations.values().stream().map(Observation::connectionId).distinct().count()).isEqualTo(2);
		// All workers have ended; audit only this invocation's doctors in a new
		// transaction.
		List<Integer> committed = independent.execute(status -> {
			for (int vet : vetIds) {
				int rows = jdbc.queryForObject("select count(*) from schedules where vet_id=?", Integer.class, vet);
				assertThat(rows).isBetween(0, 1);
				int overlaps = jdbc.queryForObject("""
						select count(*) from schedules a join schedules b
						on a.vet_id=b.vet_id and a.id<b.id
						and a.start_time<b.end_time and a.end_time>b.start_time where a.vet_id=?
						""", Integer.class, vet);
				assertThat(overlaps).isZero();
				System.out.printf("Day7 FINAL isolation=%s round=%d vet=%d rows=%d overlappingPairs=%d%n", isolation,
						round, vet, rows, overlaps);
			}
			return jdbc.queryForList("select id from schedules where vet_id in (?,?)", Integer.class, vetIds.get(0),
					vetIds.get(1));
		});
		long deadlocks = outcome.failures()
			.stream()
			.filter(failure -> classify(failure) == FailureKind.DEADLOCK)
			.count();
		System.out.printf(
				"Day7 RESULT isolation=%s round=%d success=%d deadlocks=%d otherFailures=%d committedRows=%d%n",
				isolation, round, outcome.values().size(), deadlocks, outcome.failures().size() - deadlocks,
				committed.size());
		assertThat(committed).containsExactlyInAnyOrderElementsOf(outcome.values());
		if (isolation == Isolation.READ_COMMITTED) {
			assertThat(outcome.failures()).isEmpty();
			assertThat(outcome.values()).hasSize(2);
		}
		else {
			// RR is diagnostic: record whether a deadlock occurred, without claiming it
			// must recur for every index layout or scheduling outcome.
			assertThat(outcome.values().size()).isBetween(1, 2);
			assertThat(outcome.failures()).hasSize(2 - outcome.values().size())
				.allSatisfy(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.DEADLOCK));
		}
	}

	@ParameterizedTest(name = "RC same doctor: {0}, round {1}")
	@CsvSource({ "overlap,1,30,90,1", "adjacent,1,60,120,2", "overlap,2,30,90,1", "adjacent,2,60,120,2",
			"overlap,3,30,90,1", "adjacent,3,60,120,2", "overlap,4,30,90,1", "adjacent,4,60,120,2", "overlap,5,30,90,1",
			"adjacent,5,60,120,2" })
	void sameDoctorAtReadCommitted(String scenario, int round, int secondStart, int secondEnd, int expected)
			throws Exception {
		int vet = vetIds.get(0);
		TransactionTemplate attempt = new TransactionTemplate(transactionManager);
		attempt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		attempt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
		CountDownLatch firstLocked = new CountDownLatch(1);
		CountDownLatch secondAttempted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger calls = new AtomicInteger();
		Map<Integer, Observation> observations = new ConcurrentHashMap<>();
		doAnswer(invocation -> {
			int call = calls.incrementAndGet();
			Observation observation = observe(jdbc);
			observations.put(call, observation);
			assertThat(observation.jdbcIsolation()).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
			assertThat(observation.sessionIsolation()).isEqualTo("READ-COMMITTED");
			if (call == 2)
				secondAttempted.countDown();
			Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
				.getDefaultAnswer()
				.answer(invocation);
			if (call == 1) {
				firstLocked.countDown();
				await(release, "Keep first doctor lock until second worker attempts the same lock");
			}
			return result;
		}).when(vets).findByIdForUpdate(vet);
		Outcomes<Integer> outcome = race("Day7 RC same doctor " + scenario + " round " + round, List.of(
				() -> attempt.execute(status -> schedules.createSchedule(vet, start, start.plusHours(1)).getId()),
				() -> {
					await(firstLocked, "First worker already holds doctor lock");
					return attempt.execute(status -> schedules
						.createSchedule(vet, start.plusMinutes(secondStart), start.plusMinutes(secondEnd))
						.getId());
				}), () -> {
					try {
						await(secondAttempted, "Second worker reached doctor locking query");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
		assertThat(observations).hasSize(2);
		assertThat(observations.get(1).connectionId()).isNotEqualTo(observations.get(2).connectionId());
		independent.executeWithoutResult(status -> {
			List<Integer> committed = jdbc.queryForList("select id from schedules where vet_id=? and start_time>=?",
					Integer.class, vet, start);
			int overlaps = jdbc.queryForObject("""
					select count(*) from schedules a join schedules b
					on a.vet_id=b.vet_id and a.id<b.id
					and a.start_time<b.end_time and a.end_time>b.start_time where a.vet_id=?
					""", Integer.class, vet);
			System.out.printf(
					"Day7 SAME_DOCTOR scenario=%s round=%d workers=%s success=%d failures=%d committedRows=%d overlappingPairs=%d%n",
					scenario, round, observations, outcome.values().size(), outcome.failures().size(), committed.size(),
					overlaps);
			assertThat(committed).hasSize(expected).containsExactlyInAnyOrderElementsOf(outcome.values());
			assertThat(overlaps).isZero();
		});
		assertThat(outcome.values()).hasSize(expected);
		assertThat(outcome.failures()).hasSize(2 - expected)
			.allSatisfy(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.BUSINESS_CONFLICT));
	}

	@Test
	void requiredReadCommittedDeclarationJoinsExistingRepeatableRead() {
		assertThat(AopUtils.isAopProxy(probe)).isTrue();
		int vet = vetIds.get(0);
		ProbeResult standalone = probe.create(vet, start, start.plusHours(1));
		assertThat(standalone.observation().jdbcIsolation()).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
		assertThat(standalone.observation().sessionIsolation()).isEqualTo("READ-COMMITTED");
		TransactionTemplate outer = new TransactionTemplate(transactionManager);
		outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		ProbeResult joined = outer.execute(status -> {
			Observation before = observe(jdbc);
			ProbeResult result = probe.create(vet, start.plusHours(2), start.plusHours(3));
			Observation after = observe(jdbc);
			System.out.printf("Day7 JOIN standalone=%s outerBefore=%s inner=%s outerAfter=%s outerRollback=true%n",
					standalone.observation(), before, result.observation(), after);
			assertThat(result.observation()).isEqualTo(before).isEqualTo(after);
			assertThat(result.observation().jdbcIsolation()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
			assertThat(result.observation().sessionIsolation()).isEqualTo("REPEATABLE-READ");
			status.setRollbackOnly();
			return result;
		});
		independent.executeWithoutResult(status -> {
			List<Integer> committed = jdbc.queryForList("select id from schedules where vet_id=? and start_time>=?",
					Integer.class, vet, start);
			assertThat(committed).containsExactly(standalone.scheduleId()).doesNotContain(joined.scheduleId());
			System.out.printf("Day7 JOIN FINAL committedRows=%d standalonePresent=true joinedRolledBack=true%n",
					committed.size());
		});
	}

}
