package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
class ScheduleConcurrencyMySqlTests extends ConcurrentMySqlTestSupport {

	@MockitoSpyBean
	VetRepository vets;

	@MockitoSpyBean
	ScheduleRepository scheduleRepository;

	@ParameterizedTest(name = "same doctor: {0}")
	@CsvSource({ "partial-overlap,30,90,1", "identical,0,60,1", "adjacent,60,120,2" })
	void sameDoctorSerializesBeforeCheckingOverlap(String name, int secondStart, int secondEnd, int expected)
			throws Exception {
		int vet = vetIds.get(0);
		CountDownLatch firstLocked = new CountDownLatch(1);
		CountDownLatch secondAttempted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger calls = new AtomicInteger();
		doAnswer(invocation -> {
			int call = calls.incrementAndGet();
			if (call == 2)
				secondAttempted.countDown();
			Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
				.getDefaultAnswer()
				.answer(invocation);
			if (call == 1) {
				firstLocked.countDown();
				await(release, "Release first doctor lock holder");
			}
			return result;
		}).when(vets).findByIdForUpdate(vet);

		Outcomes<Integer> outcome = race("schedule " + name,
				List.of(() -> schedules.createSchedule(vet, start, start.plusHours(1)).getId(), () -> {
					await(firstLocked, "First transaction acquired doctor lock");
					return schedules.createSchedule(vet, start.plusMinutes(secondStart), start.plusMinutes(secondEnd))
						.getId();
				}), () -> {
					try {
						await(secondAttempted, "Second transaction attempted same doctor lock");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
		int rows = count("select count(*) from schedules where vet_id=? and start_time>=?", vet, start);
		int overlapPairs = count("""
				select count(*) from schedules a join schedules b
				on a.vet_id=b.vet_id and a.id<b.id
				and a.start_time<b.end_time and a.end_time>b.start_time where a.vet_id=?
				""", vet);
		System.out.printf("Day6 schedule AFTER FIX %s: rows=%d, overlappingPairs=%d%n", name, rows, overlapPairs);
		assertThat(rows).isEqualTo(expected);
		assertThat(overlapPairs).isZero();
		assertThat(outcome.values()).hasSize(expected);
		assertThat(outcome.failures()).hasSize(2 - expected)
			.allSatisfy(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.BUSINESS_CONFLICT));
	}

	@Test
	void differentDoctorsCanHoldLocksAndCreateAtSameTime() throws Exception {
		CountDownLatch bothLocked = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		for (int vet : vetIds) {
			doAnswer(invocation -> {
				Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
					.getDefaultAnswer()
					.answer(invocation);
				bothLocked.countDown();
				await(release, "Both different-doctor locks held concurrently");
				return result;
			}).when(vets).findByIdForUpdate(vet);
		}
		Outcomes<Integer> outcome = race("different doctors",
				List.of(() -> schedules.createSchedule(vetIds.get(0), start, start.plusHours(1)).getId(),
						() -> schedules.createSchedule(vetIds.get(1), start, start.plusHours(1)).getId()),
				() -> {
					try {
						await(bothLocked, "Different doctors both acquired locks before either is released");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
		assertThat(outcome.failures()).isEmpty();
		assertThat(outcome.values()).hasSize(2);
		for (int vet : vetIds) {
			assertThat(count("select count(*) from schedules where vet_id=? and start_time=?", vet, start))
				.isEqualTo(1);
		}
		System.out.println("Day6 different doctors: both held doctor locks concurrently; rows=1 per doctor");
	}

	@Test
	void emptyDoctorRangesCanDeadlockAndMustNotBeClassifiedAsBookingConflict() throws Exception {
		// Preserve the historical RR diagnostic even though new business transactions
		// now default to RC. The Service joins this explicit worker transaction.
		TransactionTemplate repeatableRead = new TransactionTemplate(transactionManager);
		repeatableRead.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		repeatableRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		independent.executeWithoutResult(status -> {
			for (int vet : vetIds)
				jdbc.update("delete from schedules where vet_id=?", vet);
		});
		CountDownLatch bothChecked = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		for (int vet : vetIds) {
			doAnswer(invocation -> {
				Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
					.getDefaultAnswer()
					.answer(invocation);
				assertThat((List<?>) result).isEmpty();
				bothChecked.countDown();
				await(release, "Both empty current reads completed before INSERT");
				return result;
			}).when(scheduleRepository).findOverlappingIdsForUpdate(vet, start.plusHours(1), start);
		}
		Outcomes<Integer> outcome = race("empty doctor ranges diagnostic", List.of(
				() -> repeatableRead
					.execute(status -> schedules.createSchedule(vetIds.get(0), start, start.plusHours(1)).getId()),
				() -> repeatableRead
					.execute(status -> schedules.createSchedule(vetIds.get(1), start, start.plusHours(1)).getId())),
				() -> {
					try {
						await(bothChecked, "Both distinct doctors performed an empty locking range read");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
		// Known availability limitation: RR gap locks on the same empty index gap can
		// deadlock.
		// This diagnostic does NOT treat the victim as a normal HTTP 409 or successful
		// request.
		assertThat(outcome.values()).hasSize(1);
		assertThat(outcome.failures()).hasSize(1)
			.allSatisfy(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.DEADLOCK));
		int total = 0;
		for (int vet : vetIds)
			total += count("select count(*) from schedules where vet_id=?", vet);
		assertThat(total).isEqualTo(1);
		System.out.println(
				"Day6 empty range diagnostic: explicit RR, one MySQL 1213 victim, committedRows=1; bypassed retry coordinator");
	}

	@Test
	void doctorLockSurvivesRepositoryReturnUntilTransactionEnds() throws Exception {
		int vet = vetIds.get(0);
		CountDownLatch repositoryReturned = new CountDownLatch(1); // A：取得锁且 Repository
																	// 返回后
		CountDownLatch contenderFinished = new CountDownLatch(1); // B：争锁尝试结束后
		CountDownLatch release = new CountDownLatch(1); // 主线程：观察结束后
		Outcomes<Integer> outcome = race("doctor lock lifetime NOWAIT", List.of(() -> independent.execute(status -> {
			vets.findByIdForUpdate(vet).orElseThrow();
			repositoryReturned.countDown();
			try {
				await(release, "Keep transaction open after Repository returns");
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			// return vet;
			throw new RuntimeException("回滚释放锁");
		}), () -> {
			await(repositoryReturned, "Repository method already returned");
			try {
				return independent.execute(status -> jdbc
					.queryForObject("select id from vets where id=? for update nowait", Integer.class, vet));
			}
			finally {
				contenderFinished.countDown();
			}
		}), () -> {
			try {
				await(contenderFinished, "NOWAIT contender completed before releasing holder");
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
		}, release::countDown);
		assertThat(outcome.values()).isEmpty();
		assertThat(outcome.failures()).satisfiesExactlyInAnyOrder(
				failure -> assertThat(failure).isExactlyInstanceOf(RuntimeException.class).hasMessage("回滚释放锁"),
				failure -> assertThat(classify(failure)).isEqualTo(FailureKind.LOCK_NOT_AVAILABLE));
		Integer acquiredAfterRollback = independent.execute(
				status -> jdbc.queryForObject("select id from vets where id=? for update nowait", Integer.class, vet));
		assertThat(acquiredAfterRollback).isEqualTo(vet);
		System.out.println("Day6 lock lifetime: MySQL 3572 while holder active; acquired after rollback");
	}

	@Test
	void existingRepeatableReadSnapshotMustNotAllowOverlappingSchedule() {
		int vet = vetIds.get(0);
		TransactionTemplate outer = new TransactionTemplate(transactionManager);
		outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
		Throwable failure = catchThrowable(() -> outer.executeWithoutResult(status -> {
			long readerConnection = jdbc.queryForObject("select connection_id()", Long.class);
			// A real ordinary table read establishes the outer transaction's old
			// snapshot.
			jdbc.queryForObject("select count(*) from vets where id=?", Integer.class, vet);
			independent.executeWithoutResult(writer -> {
				long writerConnection = jdbc.queryForObject("select connection_id()", Long.class);
				assertThat(writerConnection).isNotEqualTo(readerConnection);
				schedules.createSchedule(vet, start, start.plusHours(1));
			});
			System.out.printf("Day6 old RR snapshot: plain overlap count=%d before locked Service call%n",
					jdbc.queryForObject("select count(*) from schedules where vet_id=? and start_time>=?",
							Integer.class, vet, start));
			schedules.createSchedule(vet, start.plusMinutes(30), start.plusMinutes(90));
		}));
		int rows = count("select count(*) from schedules where vet_id=? and start_time>=?", vet, start);
		System.out.printf("Day6 old RR snapshot final: failure=%s, committedRows=%d%n", failure, rows);
		assertThat(failure).isInstanceOf(BusinessConflictException.class);
		assertThat(rows).isEqualTo(1);
	}

}
