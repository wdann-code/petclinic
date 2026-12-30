package org.springframework.samples.petclinic.appointment;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real MySQL rollback and retry through the production RC Service proxy. The diagnostic
 * deliberately adds an opposite-order second doctor lock on FIRST attempts only, to cause
 * a real record-lock deadlock under RC. It is not a production multi-doctor lock protocol
 * and not the historical RR gap-lock diagnostic (which remains in its original test).
 */
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
class ScheduleRetryMySqlTests extends ConcurrentMySqlTestSupport {

	@Autowired
	ScheduleRetryService retry;

	@Autowired
	EntityManagerFactory entityManagerFactory;

	@Autowired
	MockMvc mvc;

	@MockitoSpyBean
	VetRepository vets;

	@MockitoSpyBean
	ScheduleRetryPolicy policy;

	// Only waiting is replaced. No database exception is mocked or manufactured.
	@MockitoBean
	ScheduleRetryBackoff backoff;

	private final Queue<Attempt> attempts = new ConcurrentLinkedQueue<>();

	private final ConcurrentHashMap<Integer, AtomicInteger> attemptNumbers = new ConcurrentHashMap<>();

	private final ThreadLocal<Attempt> currentAttempt = new ThreadLocal<>();

	record Attempt(int vet, int number, long connection, Object transactionIdentity, AtomicInteger completion,
			AtomicInteger provisionalId) {
	}

	Attempt recordAttempt(int vet) {
		assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
		Integer isolation = jdbc
			.execute((ConnectionCallback<Integer>) connection -> connection.getTransactionIsolation());
		assertThat(isolation).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
		Object transactionIdentity = TransactionSynchronizationManager.getResource(entityManagerFactory);
		assertThat(transactionIdentity).isNotNull();
		Attempt attempt = new Attempt(vet,
				attemptNumbers.computeIfAbsent(vet, ignored -> new AtomicInteger()).incrementAndGet(),
				jdbc.queryForObject("select connection_id()", Long.class), transactionIdentity, new AtomicInteger(-1),
				new AtomicInteger());
		attempts.add(attempt);
		currentAttempt.set(attempt);
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int completionStatus) {
				attempt.completion().set(completionStatus);
				System.out.printf("Day7 TX_END vet=%d attempt=%d connection=%d isolation=RC completion=%d%n", vet,
						attempt.number(), attempt.connection(), completionStatus);
			}
		});
		return attempt;
	}

	void forceRealDeadlockOnFirstAttempts(CountDownLatch bothLocked, CountDownLatch release) {
		for (int vet : vetIds) {
			// 当前是医生 A，就再锁 B；当前是 B，就再锁 A
			int otherVet = vetIds.get(0) == vet ? vetIds.get(1) : vetIds.get(0);
			doAnswer(invocation -> {
				Attempt attempt = recordAttempt(vet);
				Object result = mockingDetails(invocation.getMock()).getMockCreationSettings()
					.getDefaultAnswer()
					.answer(invocation);
				if (attempt.number() == 1) {
					// 只有第一次尝试才会进入制造死锁的代码块，这是测试中专门注入的冲突
					// A real prior write must disappear on rollback, not just the final
					// INSERT.
					attempt.provisionalId().set(insertSchedule(vet, start.plusHours(8), start.plusHours(9)));
					// 等两个事务各自取得第一把锁，再统一放行
					bothLocked.countDown();
					await(release, "Both first attempts hold different doctor locks and have a provisional write");
					// 然后请求另一位医生的锁，制造相反顺序
					jdbc.queryForObject("select id from vets where id=? for update", Integer.class, otherVet);
					// The survivor removes its probe before continuing normal business
					// logic.
					jdbc.update("delete from schedules where id=?", attempt.provisionalId().get());
				}
				return result;
			}).when(vets).findByIdForUpdate(vet);
		}
	}

	Outcomes<Integer> runFirstAttemptDeadlock(String name) throws Exception {
		CountDownLatch bothLocked = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		forceRealDeadlockOnFirstAttempts(bothLocked, release);
		return race(name, List.of(() -> retry.createSchedule(vetIds.get(0), start, start.plusHours(1)).getId(),
				() -> retry.createSchedule(vetIds.get(1), start, start.plusHours(1)).getId()), () -> {
					try {
						await(bothLocked, "Both first attempts are ready to form a real database deadlock");
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException(ex);
					}
				}, release::countDown);
	}

	void auditBookingsAndProvisionalWrites(List<Integer> successfulIds) {
		independent.executeWithoutResult(status -> {
			List<Integer> committed = jdbc.queryForList(
					"select id from schedules where vet_id in (?,?) and start_time>=?", Integer.class, vetIds.get(0),
					vetIds.get(1), start);
			assertThat(committed).containsExactlyInAnyOrderElementsOf(successfulIds);
			for (Attempt attempt : attempts) {
				if (attempt.provisionalId().get() != 0) {
					assertThat(jdbc.queryForObject("select count(*) from schedules where id=?", Integer.class,
							attempt.provisionalId().get()))
						.isZero();
				}
			}
			int overlaps = jdbc.queryForObject("""
					select count(*) from schedules a join schedules b
					on a.vet_id=b.vet_id and a.id<b.id
					and a.start_time<b.end_time and a.end_time>b.start_time where a.vet_id in (?,?)
					""", Integer.class, vetIds.get(0), vetIds.get(1));
			assertThat(overlaps).isZero();
			System.out.printf(
					"Day7 RETRY_FINAL successfulRequests=%d committedRows=%d overlappingPairs=%d provisionalRows=0%n",
					successfulIds.size(), committed.size(), overlaps);
		});
	}

	@Test
	void apiStartsAnRcTransactionAndCommitsBeforeReturning201() throws Exception {
		assertThat(AopUtils.isAopProxy(retry)).isTrue();
		doAnswer(invocation -> {
			recordAttempt(vetIds.get(0));
			return mockingDetails(invocation.getMock()).getMockCreationSettings().getDefaultAnswer().answer(invocation);
		}).when(vets).findByIdForUpdate(vetIds.get(0));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON)
			.content("{\"vetId\":%d,\"startTime\":\"%s\",\"endTime\":\"%s\"}".formatted(vetIds.get(0), start,
					start.plusHours(1))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.vetId").value(vetIds.get(0)));
		assertThat(attempts).hasSize(1);
		assertThat(attempts.peek().completion().get()).isEqualTo(TransactionSynchronization.STATUS_COMMITTED);
		assertThat(count("select count(*) from schedules where vet_id=? and start_time=?", vetIds.get(0), start))
			.isEqualTo(1);
		verifyNoInteractions(backoff);
		System.out.println("Day7 API: HTTP 201, real RC transaction committed, independent committedRows=1");
	}

	@Test
	void realDeadlockRollsBackBeforeWaitingAndRetryUsesANewTransaction() throws Exception {
		doAnswer(invocation -> {
			Attempt failed = currentAttempt.get();
			assertThat(failed).isNotNull();
			assertThat(failed.completion().get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
			assertThat(TransactionSynchronizationManager.hasResource(entityManagerFactory)).isFalse();
			assertThat(TransactionSynchronizationManager.hasResource(dataSource)).isFalse();
			assertThat(count("select count(*) from schedules where id=?", failed.provisionalId().get())).isZero();
			System.out.printf(
					"Day7 BACKOFF vet=%d failedAttempt=%d rollbackComplete=true transactionResourcesBound=false provisionalRows=0%n",
					failed.vet(), failed.number());
			return null;
		}).when(backoff).pauseBeforeRetry(1);
		Outcomes<Integer> outcome = runFirstAttemptDeadlock("Day7 real RC deadlock recovery");
		assertThat(outcome.failures()).isEmpty();
		assertThat(outcome.values()).hasSize(2);
		assertThat(attempts).hasSize(3);
		Attempt failed = attempts.stream()
			.filter(a -> a.completion().get() == TransactionSynchronization.STATUS_ROLLED_BACK)
			.findFirst()
			.orElseThrow();
		Attempt retried = attempts.stream()
			.filter(a -> a.vet() == failed.vet() && a.number() == 2)
			.findFirst()
			.orElseThrow();
		assertThat(retried.transactionIdentity()).isNotSameAs(failed.transactionIdentity());
		assertThat(retried.completion().get()).isEqualTo(TransactionSynchronization.STATUS_COMMITTED);
		assertThat(attempts.stream()
			.filter(a -> a.completion().get() == TransactionSynchronization.STATUS_COMMITTED)
			.count()).isEqualTo(2);
		verify(backoff).pauseBeforeRetry(1);
		auditBookingsAndProvisionalWrites(outcome.values());
		System.out.println(
				"Day7 RECOVERY: real MySQL deadlock, rollback=1 commit=2 attempts=3; both legal requests succeeded");
	}

	@Test
	void actualDeadlockExhaustionLeavesNoVictimWrites() throws Exception {
		// One allowed attempt makes real exhaustion deterministic for whichever worker
		// MySQL chooses as victim. Production remains THREE; its bound has unit coverage.
		doReturn(1).when(policy).maxAttempts();
		Outcomes<Integer> outcome = runFirstAttemptDeadlock("Day7 real deadlock exhaustion, test maxAttempts=1");
		assertThat(outcome.values()).hasSize(1);
		assertThat(outcome.failures()).singleElement().satisfies(failure -> {
			assertThat(failure).isInstanceOf(ScheduleTemporarilyUnavailableException.class);
			assertThat(((ScheduleTemporarilyUnavailableException) failure).getAttempts()).isEqualTo(1);
			assertThat(classify(failure)).isEqualTo(FailureKind.DEADLOCK);
		});
		assertThat(attempts).hasSize(2);
		assertThat(attempts.stream()
			.filter(a -> a.completion().get() == TransactionSynchronization.STATUS_ROLLED_BACK)
			.count()).isEqualTo(1);
		verifyNoInteractions(backoff);
		auditBookingsAndProvisionalWrites(outcome.values());
		System.out.println(
				"Day7 EXHAUSTION: test maxAttempts=1, real 1213, victim provisional writes rolled back, survivorRows=1");
	}

	@Test
	void rejectsOuterTransactionBeforeAccessingRepositories() {
		independent.executeWithoutResult(
				status -> assertThatThrownBy(() -> retry.createSchedule(vetIds.get(0), start, start.plusHours(1)))
					.isInstanceOf(IllegalTransactionStateException.class));
		verifyNoInteractions(vets, backoff);
		assertThat(count("select count(*) from schedules where vet_id=? and start_time>=?", vetIds.get(0), start))
			.isZero();
		System.out.println("Day7 OUTER: existing transaction rejected before business SQL, newRows=0");
	}

	@Test
	void lockTimeoutIsNotRetriedAndSpringRollsBackTheWholeBusinessTransaction() throws Exception {
		int vet = vetIds.get(0);
		int otherVet = vetIds.get(1);
		CountDownLatch holderLocked = new CountDownLatch(1);
		CountDownLatch contenderFinished = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		doAnswer(invocation -> {
			Attempt attempt = recordAttempt(vet);
			attempt.provisionalId().set(insertSchedule(otherVet, start.plusHours(8), start.plusHours(9)));
			return mockingDetails(invocation.getMock()).getMockCreationSettings().getDefaultAnswer().answer(invocation);
		}).when(vets).findByIdForUpdate(vet);
		Outcomes<Integer> outcome = race("Day7 actual 1205, no retry", List.of(() -> independent.execute(status -> {
			jdbc.queryForObject("select id from vets where id=? for update", Integer.class, vet);
			holderLocked.countDown();
			try {
				await(release, "Hold doctor until lock timeout transaction has finished");
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			return 0;
		}), () -> {
			await(holderLocked, "Contender starts after holder acquired doctor lock");
			try {
				return retry.createSchedule(vet, start, start.plusHours(1)).getId();
			}
			finally {
				contenderFinished.countDown();
			}
		}), () -> {
			try {
				await(contenderFinished, "Contender has completed rollback after its timeout");
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
		}, release::countDown);
		assertThat(outcome.values()).containsExactly(0);
		assertThat(outcome.failures()).singleElement()
			.satisfies(failure -> assertThat(classify(failure)).isEqualTo(FailureKind.LOCK_WAIT_TIMEOUT));
		assertThat(attempts).hasSize(1);
		assertThat(attempts.peek().completion().get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
		verify(vets, times(1)).findByIdForUpdate(vet);
		verifyNoInteractions(backoff);
		auditBookingsAndProvisionalWrites(List.of());
		System.out
			.println("Day7 TIMEOUT: real 1205, businessAttempts=1, no retry, Spring rollback removed prior write");
	}

}
