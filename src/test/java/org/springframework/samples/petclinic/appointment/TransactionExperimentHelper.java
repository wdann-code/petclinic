package org.springframework.samples.petclinic.appointment;

import java.io.IOException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Test-only transaction experiments; never exposed as a business API. */
class TransactionExperimentHelper {

	private final JdbcTemplate jdbc;

	private final TransactionParticipant participant;

	TransactionExperimentHelper(JdbcTemplate jdbc, TransactionParticipant participant) {
		this.jdbc = jdbc;
		this.participant = participant;
	}

	@Transactional
	void writeThenFail(String marker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		throw new RuntimeException("day5test");
	}

	@Transactional
	void writeTwoThenFail(String firstMarker, String secondMarker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", firstMarker, "TxTest");
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", secondMarker, "TxTest");
		throw new RuntimeException("two-writes-failed");
	}

	@Transactional
	void writeThenThrowChecked(String marker) throws IOException {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		throw new IOException("checked-failure");
	}

	@Transactional(rollbackFor = IOException.class)
	void writeThenRollBackChecked(String marker) throws IOException {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		throw new IOException("checked-failure");
	}

	@Transactional
	void writeOuterAndRequiredThenFail(String firstMarker, String secondMarker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", firstMarker, "TxTest");
		boolean innerStartedNewTransaction = participant.writeRequired(secondMarker);
		if (innerStartedNewTransaction) {
			throw new IllegalStateException("REQUIRED unexpectedly started a new transaction");
		}
		System.out.println("Day5 REQUIRED: inner isNewTransaction=false; inner returned normally");
		throw new RuntimeException("outer-required-failed");
	}

	@Transactional
	void writeOuterAndRequiresNewThenFail(String firstMarker, String secondMarker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", firstMarker, "TxTest");
		boolean innerStartedNewTransaction = participant.writeRequiresNew(secondMarker);
		if (!innerStartedNewTransaction) {
			throw new IllegalStateException("REQUIRES_NEW did not start a new transaction");
		}
		System.out.println("Day5 REQUIRES_NEW: inner isNewTransaction=true; inner committed before outer failure");
		throw new RuntimeException("outer-requires-new-failed");
	}

	@Transactional
	void writeOuterAndSelfInvokeThenFail(String firstMarker, String secondMarker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", firstMarker, "TxTest");
		Long outerConnection = jdbc.queryForObject("select connection_id()", Long.class);
		Long innerConnection = this.writeSelfRequiresNew(secondMarker);
		if (!outerConnection.equals(innerConnection)) {
			throw new IllegalStateException("Self-invocation unexpectedly changed database connection");
		}
		System.out.println("Day5 self-invocation: same MySQL connection; inner returned normally");
		throw new RuntimeException("outer-self-invocation-failed");
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	Long writeSelfRequiresNew(String marker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		return jdbc.queryForObject("select connection_id()", Long.class);
	}

	@Transactional
	void catchInnerFailureAndReturn(String firstMarker, String secondMarker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", firstMarker, "TxTest");
		try {
			participant.writeRequiredThenFail(secondMarker);
		}
		catch (IllegalStateException exception) {
			if (!"inner-failed".equals(exception.getMessage())) {
				throw exception;
			}
			System.out.println("Day5 rollback-only: outer caught inner exception and returned");
		}
	}

}
