package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleRetryPolicyTests {

	private final ScheduleRetryPolicy policy = new ScheduleRetryPolicy();

	@Test
	void allowsOnlyThreeTotalAttemptsAndRecognizesTheObservedMySqlDeadlock() {
		assertThat(policy.maxAttempts()).isEqualTo(3);
		assertThat(policy.isRetryable(deadlock())).isTrue();
	}

	@ParameterizedTest(name = "do not retry {0}")
	@MethodSource("notRetryable")
	void rejectsOtherFailures(String name, RuntimeException failure) {
		assertThat(policy.isRetryable(failure)).isFalse();
	}

	static Stream<Arguments> notRetryable() {
		return Stream.of(Arguments.of("business conflict", new BusinessConflictException("overlap")),
				Arguments.of("unique key",
						new DataIntegrityViolationException("duplicate", new SQLException("duplicate", "23000", 1062))),
				Arguments.of("lock timeout",
						new CannotAcquireLockException("timeout", new SQLException("timeout", "HY000", 1205))),
				Arguments.of("unknown state",
						new CannotAcquireLockException("unknown", new SQLException("unknown", "40001", 0))),
				Arguments.of("connection failure",
						new CannotAcquireLockException("connection", new SQLException("connection", "08006", 1213))),
				Arguments.of("unclassified runtime failure", new IllegalStateException("unknown")),
				Arguments.of("unknown commit result", new TransactionSystemException("commit failed", deadlock())),
				Arguments.of("cleanup failure", withSuppressedFailure()),
				Arguments.of("secondary SQL failure", withSecondarySqlFailure()),
				Arguments.of("malformed cause cycle", withCauseCycle()));
	}

	static CannotAcquireLockException deadlock() {
		return new CannotAcquireLockException("deadlock", new SQLException("deadlock", "40001", 1213));
	}

	private static RuntimeException withSuppressedFailure() {
		RuntimeException failure = deadlock();
		failure.addSuppressed(new IllegalStateException("rollback cleanup failed"));
		return failure;
	}

	private static RuntimeException withSecondarySqlFailure() {
		SQLException failure = new SQLException("deadlock", "40001", 1213);
		failure.setNextException(new SQLException("connection lost", "08006", 0));
		return new CannotAcquireLockException("multiple failures", failure);
	}

	private static RuntimeException withCauseCycle() {
		SQLException sql = new SQLException("deadlock", "40001", 1213);
		RuntimeException failure = new CannotAcquireLockException("cycle", sql);
		sql.initCause(failure);
		return failure;
	}

}
