package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * Conservative classification, used only AFTER the transactional proxy has returned an
 * exception. Classification alone does not establish a transaction boundary.
 */
@Component
public class ScheduleRetryPolicy {

	public int maxAttempts() {
		return 3;
	}

	public boolean isRetryable(RuntimeException failure) {
		if (!(failure instanceof DataAccessException)) {
			return false;
		}
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		boolean deadlock = false;
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			// Fail closed for rollback/commit failures, secondary cleanup failures and
			// malformed cause chains. Do not infer success of rollback from error text.
			if (!visited.add(cause) || cause instanceof TransactionException || cause.getSuppressed().length > 0) {
				return false;
			}
			if (cause instanceof SQLException sql) {
				if (sql.getErrorCode() != 1213 || !"40001".equals(sql.getSQLState())
						|| sql.getNextException() != null) {
					return false;
				}
				deadlock = true;
			}
		}
		return deadlock;
	}

}
