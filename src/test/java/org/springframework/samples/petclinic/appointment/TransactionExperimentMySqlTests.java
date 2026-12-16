package org.springframework.samples.petclinic.appointment;

import java.io.IOException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real commits and rollbacks: deliberately no test-level @Transactional. */
@SpringBootTest(properties = { "spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none",
		"spring.jpa.open-in-view=false", "spring.docker.compose.enabled=false",
		"petclinic.testcontainers.enabled=false" })
@ActiveProfiles("mysql")
@EnabledIfSystemProperty(named = "petclinic.mysql.transactions", matches = "true")
@Import(TransactionExperimentMySqlTests.ExperimentConfiguration.class)
class TransactionExperimentMySqlTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class ExperimentConfiguration {

		@Bean
		TransactionExperimentHelper transactionExperimentHelper(JdbcTemplate jdbc, TransactionParticipant participant) {
			return new TransactionExperimentHelper(jdbc, participant);
		}

		@Bean
		TransactionParticipant transactionParticipant(JdbcTemplate jdbc) {
			return new TransactionParticipant(jdbc);
		}

	}

	@Autowired
	private TransactionExperimentHelper helper;

	@Autowired
	private TransactionParticipant participant;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private TransactionTemplate independentTransaction;

	private String marker;

	private String firstMarker;

	private String secondMarker;

	private boolean fixtureScopeVerified;

	@BeforeEach
	void prepareIndependentTransactions() {
		assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
		assertThat(AopUtils.isAopProxy(helper)).isTrue();
		assertThat(AopUtils.isAopProxy(participant)).isTrue();
		assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("8.4.");
		independentTransaction = new TransactionTemplate(transactionManager);
		independentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		// Fits vets.first_name (VARCHAR(30)); exact marker plus last_name scopes cleanup.
		marker = "D5" + UUID.randomUUID().toString().replace("-", "").substring(0, 28);
		firstMarker = marker.substring(0, 29) + "A";
		secondMarker = marker.substring(0, 29) + "B";
		for (String fixtureMarker : new String[] { marker, firstMarker, secondMarker }) {
			assertThat(countMarkerInNewTransaction(fixtureMarker)).isZero();
		}
		fixtureScopeVerified = true;
	}

	@Test
	void shouldRollBackRuntimeException() {
		assertThatThrownBy(() -> helper.writeThenFail(marker)).isInstanceOf(RuntimeException.class)
			.hasMessage("day5test");
		assertThat(countMarkerInNewTransaction(marker)).isZero();
	}

	@Test
	void shouldRollBackBothWritesAtomically() {
		assertThatThrownBy(() -> helper.writeTwoThenFail(firstMarker, secondMarker))
			.isInstanceOf(RuntimeException.class)
			.hasMessage("two-writes-failed");
		int firstCount = countMarkerInNewTransaction(firstMarker);
		int secondCount = countMarkerInNewTransaction(secondMarker);
		assertThat(firstCount).as("First INSERT must roll back").isZero();
		assertThat(secondCount).as("Second INSERT must roll back").isZero();
		System.out.printf("Day5 atomicity: first=%d, second=%d%n", firstCount, secondCount);
	}

	@Test
	void shouldCommitDespiteCheckedExceptionByDefault() {
		assertThatThrownBy(() -> helper.writeThenThrowChecked(marker)).isInstanceOf(IOException.class)
			.hasMessage("checked-failure");
		int count = countMarkerInNewTransaction(marker);
		assertThat(count).as("Default checked exception rule commits the INSERT").isEqualTo(1);
		System.out.printf("Day5 checked default: committed count=%d%n", count);
	}

	@Test
	void shouldRollBackCheckedExceptionWhenConfigured() {
		assertThatThrownBy(() -> helper.writeThenRollBackChecked(marker)).isInstanceOf(IOException.class)
			.hasMessage("checked-failure");
		int count = countMarkerInNewTransaction(marker);
		assertThat(count).as("rollbackFor includes IOException").isZero();
		System.out.printf("Day5 checked rollbackFor: count=%d%n", count);
	}

	@Test
	void shouldRollBackOuterAndRequiredParticipant() {
		assertThatThrownBy(() -> helper.writeOuterAndRequiredThenFail(firstMarker, secondMarker))
			.isInstanceOf(RuntimeException.class)
			.hasMessage("outer-required-failed");
		int firstCount = countMarkerInNewTransaction(firstMarker);
		int secondCount = countMarkerInNewTransaction(secondMarker);
		assertThat(firstCount).as("Outer write must roll back").isZero();
		assertThat(secondCount).as("REQUIRED participant must roll back with outer transaction").isZero();
		System.out.printf("Day5 REQUIRED: outer=%d, inner=%d%n", firstCount, secondCount);
	}

	@Test
	void shouldKeepRequiresNewWriteWhenOuterRollsBack() {
		assertThatThrownBy(() -> helper.writeOuterAndRequiresNewThenFail(firstMarker, secondMarker))
			.isInstanceOf(RuntimeException.class)
			.hasMessage("outer-requires-new-failed");
		int firstCount = countMarkerInNewTransaction(firstMarker);
		int secondCount = countMarkerInNewTransaction(secondMarker);
		assertThat(firstCount).as("Outer transaction must roll back A").isZero();
		assertThat(secondCount).as("Independent inner transaction must preserve B").isEqualTo(1);
		System.out.printf("Day5 REQUIRES_NEW: outer=%d, inner=%d%n", firstCount, secondCount);
	}

	@Test
	void shouldIgnoreRequiresNewOnSelfInvocationAndRollBackBothWrites() {
		assertThatThrownBy(() -> helper.writeOuterAndSelfInvokeThenFail(firstMarker, secondMarker))
			.isInstanceOf(RuntimeException.class)
			.hasMessage("outer-self-invocation-failed");
		int firstCount = countMarkerInNewTransaction(firstMarker);
		int secondCount = countMarkerInNewTransaction(secondMarker);
		assertThat(firstCount).as("Outer write must roll back").isZero();
		assertThat(secondCount).as("Self-invoked method shares the outer transaction").isZero();
		System.out.printf("Day5 self-invocation: outer=%d, inner=%d%n", firstCount, secondCount);
	}

	@Test
	void caughtRequiredFailureStillCausesUnexpectedRollback() {
		assertThatThrownBy(() -> helper.catchInnerFailureAndReturn(firstMarker, secondMarker))
			.isInstanceOf(UnexpectedRollbackException.class);
		int firstCount = countMarkerInNewTransaction(firstMarker);
		int secondCount = countMarkerInNewTransaction(secondMarker);
		assertThat(firstCount).isZero();
		assertThat(secondCount).isZero();
		System.out.printf("Day5 rollback-only: outer=%d, inner=%d%n", firstCount, secondCount);
	}

	private int countMarkerInNewTransaction(String queriedMarker) {
		return independentTransaction
			.execute(status -> jdbc.queryForObject("select count(*) from vets where first_name=? and last_name=?",
					Integer.class, queriedMarker, "TxTest"));
	}

	@AfterEach
	void cleanAndVerifyOnlyThisFixture() {
		if (!fixtureScopeVerified) {
			return;
		}
		independentTransaction.executeWithoutResult(status -> {
			for (String fixtureMarker : new String[] { marker, firstMarker, secondMarker }) {
				jdbc.update("delete from vets where first_name=? and last_name=?", fixtureMarker, "TxTest");
			}
		});
		for (String fixtureMarker : new String[] { marker, firstMarker, secondMarker }) {
			assertThat(countMarkerInNewTransaction(fixtureMarker)).as("Experiment fixture must be absent after cleanup")
				.isZero();
		}
		System.out.println("Day5 cleanup: all three fixture markers have count=0");
	}

}
