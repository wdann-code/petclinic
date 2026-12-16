package org.springframework.samples.petclinic.appointment;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/** A separate test Bean so calls enter its transaction proxy. */
class TransactionParticipant {

	private final JdbcTemplate jdbc;

	TransactionParticipant(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(propagation = Propagation.REQUIRED)
	boolean writeRequired(String marker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		return TransactionAspectSupport.currentTransactionStatus().isNewTransaction();
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	boolean writeRequiresNew(String marker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		return TransactionAspectSupport.currentTransactionStatus().isNewTransaction();
	}

	@Transactional
	void writeRequiredThenFail(String marker) {
		jdbc.update("insert into vets (first_name, last_name) values (?, ?)", marker, "TxTest");
		throw new IllegalStateException("inner-failed");
	}

}
