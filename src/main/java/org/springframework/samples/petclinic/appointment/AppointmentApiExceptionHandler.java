package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Shared error handling for appointment-module REST controllers.
 */
@RestControllerAdvice(basePackageClasses = ScheduleRestController.class)
public class AppointmentApiExceptionHandler {

	private static final Logger logger = LoggerFactory.getLogger(AppointmentApiExceptionHandler.class);

	@ExceptionHandler(ScheduleTemporarilyUnavailableException.class)
	ProblemDetail scheduleTemporarilyUnavailable(ScheduleTemporarilyUnavailableException exception) {
		logger.warn("Schedule creation temporarily unavailable: attempts={}", exception.getAttempts());
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "排班创建暂时不可用，请稍后重试");
	}

	@ExceptionHandler(InvalidRequestException.class)
	ProblemDetail invalidRequest(InvalidRequestException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(ResourceNotFoundException.class)
	ProblemDetail resourceNotFound(ResourceNotFoundException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
	}

	@ExceptionHandler(BusinessConflictException.class)
	ProblemDetail businessConflict(BusinessConflictException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail validationFailed(MethodArgumentNotValidException exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请求字段校验失败");
		Map<String, String> errors = new LinkedHashMap<>();
		exception.getBindingResult()
			.getFieldErrors()
			.forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
		problem.setProperty("errors", errors);
		return problem;
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail integrityViolation(DataIntegrityViolationException exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation && violation.getErrorCode() == 1062) {
				String constraint = violation.getConstraintName();
				if ("active_schedule_id".equals(constraint) || "appointments.active_schedule_id".equals(constraint)) {
					return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "排班已被预约");
				}
			}
		}
		// Foreign keys, other indexes and unknown integrity errors are not booking
		// conflicts.
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "数据写入失败");
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ProblemDetail unreadableRequest(HttpMessageNotReadableException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请求 JSON 或字段格式不正确");
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ProblemDetail invalidParameterType(MethodArgumentTypeMismatchException exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请求参数格式不正确");
	}

	@ExceptionHandler(DataAccessException.class)
	ProblemDetail databaseFailure(DataAccessException exception) {
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable cause = exception; cause != null && visited.add(cause); cause = cause.getCause()) {
			if (cause instanceof SQLException sql && (sql.getErrorCode() == 1213 || sql.getErrorCode() == 1205)) {
				logger.warn("Database temporarily unavailable: mysqlCode={}, category={}", sql.getErrorCode(),
						sql.getErrorCode() == 1213 ? "DEADLOCK" : "LOCK_WAIT_TIMEOUT");
				return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "数据库暂时繁忙，请稍后重试");
			}
		}
		logger.error("Database request failed: category={}", exception.getClass().getSimpleName());
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "数据访问失败");
	}

	@ExceptionHandler(RuntimeException.class)
	ProblemDetail unexpectedFailure(RuntimeException exception) {
		logger.error("Request failed: category={}", exception.getClass().getSimpleName());
		return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "请求处理失败");
	}

}
