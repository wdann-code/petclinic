package org.springframework.samples.petclinic.appointment;

public class BusinessConflictException extends RuntimeException {

	public BusinessConflictException(String message) {
		super(message);
	}

}
