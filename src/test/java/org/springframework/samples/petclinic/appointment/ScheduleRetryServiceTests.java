package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.stream.Stream;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Mocked calls verify control flow only, not real transactions or deadlock recovery.
 */
class ScheduleRetryServiceTests {

	private static final LocalDateTime START = LocalDateTime.of(2030, 1, 2, 13, 0);

	private static final LocalDateTime END = START.plusHours(1);

	private final ScheduleService schedules = mock(ScheduleService.class);

	private final ScheduleRetryBackoff backoff = mock(ScheduleRetryBackoff.class);

	private final ScheduleRetryService service = new ScheduleRetryService(schedules, new ScheduleRetryPolicy(),
			backoff);

	@AfterEach
	void clearTestThreadInterruptFlag() {
		Thread.interrupted();
	}

	@Test
	void shouldCatchAnIdentifiedDeadlockThrownByTheTransactionProxyDuringCommit() throws Exception {
		// A mocked transaction manager verifies proxy ordering, not real DB rollback.
		PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
		when(manager.getTransaction(any(TransactionDefinition.class)))
			.thenAnswer(call -> new SimpleTransactionStatus());
		doThrow(deadlock()).doNothing().when(manager).commit(any(TransactionStatus.class));
		Schedule result = new Schedule();
		when(schedules.createSchedule(1, START, END)).thenReturn(result);
		ProxyFactory factory = new ProxyFactory(schedules);
		factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
		ScheduleService transactional = (ScheduleService) factory.getProxy();
		var coordinator = new ScheduleRetryService(transactional, new ScheduleRetryPolicy(), backoff);
		assertThat(coordinator.createSchedule(1, START, END)).isSameAs(result);
		var order = inOrder(manager, schedules, backoff);
		order.verify(manager).getTransaction(any(TransactionDefinition.class));
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(manager).commit(any(TransactionStatus.class));
		order.verify(backoff).pauseBeforeRetry(1);
		order.verify(manager).getTransaction(any(TransactionDefinition.class));
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(manager).commit(any(TransactionStatus.class));
		order.verifyNoMoreInteractions();
	}

	@Test
	void shouldNotRetryAnUnknownCommitResultFromTheTransactionProxy() {
		PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
		when(manager.getTransaction(any(TransactionDefinition.class)))
			.thenAnswer(call -> new SimpleTransactionStatus());
		RuntimeException failure = new TransactionSystemException("commit reply lost");
		doThrow(failure).when(manager).commit(any(TransactionStatus.class));
		when(schedules.createSchedule(1, START, END)).thenReturn(new Schedule());
		ProxyFactory factory = new ProxyFactory(schedules);
		factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
		var coordinator = new ScheduleRetryService((ScheduleService) factory.getProxy(), new ScheduleRetryPolicy(),
				backoff);
		assertThatThrownBy(() -> coordinator.createSchedule(1, START, END)).isSameAs(failure);
		verify(schedules).createSchedule(1, START, END);
		verify(manager).commit(any(TransactionStatus.class));
		verifyNoInteractions(backoff);
	}

	@Test
	void shouldReturnFirstSuccessWithoutWaiting() {
		Schedule result = new Schedule();
		when(schedules.createSchedule(1, START, END)).thenReturn(result);
		assertThat(service.createSchedule(1, START, END)).isSameAs(result);
		assertThat(Thread.currentThread().isInterrupted()).isFalse();
		verify(schedules).createSchedule(1, START, END);
		verifyNoMoreInteractions(schedules);
		verifyNoInteractions(backoff);
	}

	@Test
	void shouldWaitAfterFirstDeadlockAndThenReturnSecondSuccess() throws Exception {
		Schedule result = new Schedule();
		when(schedules.createSchedule(1, START, END)).thenThrow(deadlock()).thenReturn(result);
		assertThat(service.createSchedule(1, START, END)).isSameAs(result);
		assertThat(Thread.currentThread().isInterrupted()).isFalse();
		var order = inOrder(schedules, backoff);
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(backoff).pauseBeforeRetry(1);
		order.verify(schedules).createSchedule(1, START, END);
		order.verifyNoMoreInteractions();
	}

	@Test
	void shouldAllowTheThirdAttemptToSucceedWithoutAnotherWait() throws Exception {
		Schedule result = new Schedule();
		when(schedules.createSchedule(1, START, END)).thenThrow(deadlock(), deadlock()).thenReturn(result);
		assertThat(service.createSchedule(1, START, END)).isSameAs(result);
		assertThat(Thread.currentThread().isInterrupted()).isFalse();
		var order = inOrder(schedules, backoff);
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(backoff).pauseBeforeRetry(1);
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(backoff).pauseBeforeRetry(2);
		order.verify(schedules).createSchedule(1, START, END);
		order.verifyNoMoreInteractions();
	}

	@Test
	void shouldStopAfterThreeAttemptsAndWaitOnlyTwice() throws Exception {
		RuntimeException failure = deadlock();
		when(schedules.createSchedule(1, START, END)).thenThrow(failure);
		assertThatThrownBy(() -> service.createSchedule(1, START, END))
			.isInstanceOf(ScheduleTemporarilyUnavailableException.class)
			.hasCause(failure)
			.satisfies(
					error -> assertThat(((ScheduleTemporarilyUnavailableException) error).getAttempts()).isEqualTo(3));
		var order = inOrder(schedules, backoff);
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(backoff).pauseBeforeRetry(1);
		order.verify(schedules).createSchedule(1, START, END);
		order.verify(backoff).pauseBeforeRetry(2);
		order.verify(schedules).createSchedule(1, START, END);
		order.verifyNoMoreInteractions();
	}

	@ParameterizedTest(name = "propagate without retry: {0}")
	@MethodSource("permanentOrUnknownFailures")
	void shouldPropagateNonRetryableFailureUnchanged(String name, RuntimeException failure) {
		when(schedules.createSchedule(1, START, END)).thenThrow(failure);
		assertThatThrownBy(() -> service.createSchedule(1, START, END)).isSameAs(failure);
		verify(schedules).createSchedule(1, START, END);
		verifyNoMoreInteractions(schedules);
		verifyNoInteractions(backoff);
	}

	static Stream<Arguments> permanentOrUnknownFailures() {
		return Stream.of(Arguments.of("overlap", new BusinessConflictException("overlap")),
				Arguments.of("active booking unique index",
						new DataIntegrityViolationException("duplicate", new ConstraintViolationException("duplicate",
								new SQLException("duplicate", "23000", 1062), "appointments.active_schedule_id"))),
				Arguments.of("unknown runtime error", new IllegalStateException("unknown")),
				Arguments.of("1205 lock timeout",
						new CannotAcquireLockException("timeout", new SQLException("timeout", "HY000", 1205))),
				Arguments.of("unknown commit result", new TransactionSystemException("commit uncertain", deadlock())),
				Arguments.of("invalid request", new InvalidRequestException("invalid")),
				Arguments.of("missing doctor", new ResourceNotFoundException("missing")));
	}

	@Test
	void shouldStopAndRestoreInterruptFlagWhenWaitingIsInterrupted() throws Exception {
		when(schedules.createSchedule(1, START, END)).thenThrow(deadlock());
		InterruptedException interruption = new InterruptedException("stop");
		doThrow(interruption).when(backoff).pauseBeforeRetry(1);
		assertThatThrownBy(() -> service.createSchedule(1, START, END))
			.isInstanceOf(ScheduleTemporarilyUnavailableException.class)
			.hasCause(interruption)
			.satisfies(
					error -> assertThat(((ScheduleTemporarilyUnavailableException) error).getAttempts()).isEqualTo(1));
		assertThat(Thread.currentThread().isInterrupted()).isTrue();
		verify(schedules, times(1)).createSchedule(1, START, END);
		verify(backoff).pauseBeforeRetry(1);
		verifyNoMoreInteractions(schedules, backoff);
	}

	private static RuntimeException deadlock() {
		return ScheduleRetryPolicyTests.deadlock();
	}

}
