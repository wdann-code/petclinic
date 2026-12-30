package org.springframework.samples.petclinic.appointment;

import java.time.LocalDateTime;
import java.util.List;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ScheduleRestController.class)
class ScheduleRestControllerTests {

	private static final LocalDateTime START = LocalDateTime.of(2030, 1, 2, 11, 0);

	private static final LocalDateTime END = START.plusHours(1);

	private static final String REQUEST = """
			{"vetId":1,"startTime":"2030-01-02T11:00:00","endTime":"2030-01-02T12:00:00"}
			""";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private ScheduleService schedules;

	@MockitoBean
	private ScheduleRetryService scheduleCreation;

	@Test
	void shouldReturn503AfterRetryExhaustionWithoutExposingCause() throws Exception {
		given(scheduleCreation.createSchedule(1, START, END)).willThrow(
				new ScheduleTemporarilyUnavailableException(3, new IllegalStateException("internal SQL secret")));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isServiceUnavailable())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(503))
			.andExpect(jsonPath("$.detail").value("排班创建暂时不可用，请稍后重试"))
			.andExpect(jsonPath("$.cause").doesNotExist())
			.andExpect(jsonPath("$.stackTrace").doesNotExist());
		verifyNoInteractions(schedules);
	}

	@Test
	void shouldNotMislabelDeadlockOrLockTimeoutAs409() throws Exception {
		for (int code : new int[] { 1213, 1205 }) {
			willThrow(new CannotAcquireLockException("internal SQL secret",
					new SQLException("internal SQL secret", code == 1213 ? "40001" : "HY000", code)))
				.given(scheduleCreation)
				.createSchedule(1, START, END);
			mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
				.andExpect(status().isServiceUnavailable())
				.andExpect(jsonPath("$.detail").value("数据库暂时繁忙，请稍后重试"));
		}
	}

	@Test
	void shouldHideUnknownDatabaseAndRuntimeFailures() throws Exception {
		given(scheduleCreation.createSchedule(1, START, END))
			.willThrow(new DataAccessResourceFailureException("internal SQL secret"));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.detail").value("数据访问失败"));
		willThrow(new IllegalStateException("internal secret")).given(scheduleCreation).createSchedule(1, START, END);
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.detail").value("请求处理失败"));
	}

	@Test
	void shouldReturnCreatedScheduleDto() throws Exception {
		Vet vet = new Vet();
		vet.setId(1);
		Schedule saved = new Schedule();
		saved.setId(42);
		saved.setVet(vet);
		saved.setStartTime(START);
		saved.setEndTime(END);
		given(scheduleCreation.createSchedule(1, START, END)).willReturn(saved);
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isCreated())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$", aMapWithSize(4)))
			.andExpect(jsonPath("$.id").value(42))
			.andExpect(jsonPath("$.vetId").value(1))
			.andExpect(jsonPath("$.startTime").value("2030-01-02T11:00:00"))
			.andExpect(jsonPath("$.endTime").value("2030-01-02T12:00:00"))
			.andExpect(jsonPath("$.vet").doesNotExist());
		verify(scheduleCreation).createSchedule(1, START, END);
	}

	@Test
	void shouldRejectMissingRequiredFieldsBeforeCallingService() throws Exception {
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(400))
			.andExpect(jsonPath("$.errors.vetId").exists())
			.andExpect(jsonPath("$.errors.startTime").exists())
			.andExpect(jsonPath("$.errors.endTime").exists());
		verifyNoInteractions(schedules, scheduleCreation);
	}

	@Test
	void shouldRejectNonPositiveVetIdBeforeCallingService() throws Exception {
		for (int id : new int[] { 0, -1 }) {
			mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON)
				.content(REQUEST.replace("\"vetId\":1", "\"vetId\":" + id)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors.vetId").exists());
		}
		verifyNoInteractions(schedules, scheduleCreation);
	}

	@Test
	void shouldRejectMalformedJsonAndTimeBeforeCallingService() throws Exception {
		for (String body : new String[] { "{", REQUEST.replace("2030-01-02T11:00:00", "invalid-time") }) {
			mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400));
		}
		verifyNoInteractions(schedules, scheduleCreation);
	}

	@Test
	void shouldMapBusinessTimeErrorToBadRequest() throws Exception {
		given(scheduleCreation.createSchedule(1, START, END)).willThrow(new InvalidRequestException("时间不合法"));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.detail").value("时间不合法"));
	}

	@Test
	void shouldMapMissingVetToNotFound() throws Exception {
		given(scheduleCreation.createSchedule(1, START, END)).willThrow(new ResourceNotFoundException("医生不存在"));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.status").value(404));
	}

	@Test
	void shouldMapOverlapToConflict() throws Exception {
		given(scheduleCreation.createSchedule(1, START, END)).willThrow(new BusinessConflictException("排班重叠"));
		mvc.perform(post("/api/schedules").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.status").value(409));
	}

	@Test
	void shouldReturnMultipleDtosAndDefaultToAllSchedules() throws Exception {
		given(schedules.findSchedules(1, false)).willReturn(List.of(schedule(42, START), schedule(43, END)));
		mvc.perform(get("/api/vets/1/schedules"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(2))
			.andExpect(jsonPath("$[0]", aMapWithSize(4)))
			.andExpect(jsonPath("$[0].id").value(42))
			.andExpect(jsonPath("$[0].vetId").value(1))
			.andExpect(jsonPath("$[0].startTime").value("2030-01-02T11:00:00"))
			.andExpect(jsonPath("$[0].endTime").value("2030-01-02T12:00:00"))
			.andExpect(jsonPath("$[1].id").value(43))
			.andExpect(jsonPath("$[0].vet").doesNotExist());
		verify(schedules).findSchedules(1, false);
	}

	@Test
	void shouldForwardAvailableOnlyFlag() throws Exception {
		given(schedules.findSchedules(1, true)).willReturn(List.of(schedule(42, START)));
		mvc.perform(get("/api/vets/1/schedules").param("availableOnly", "true"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].id").value(42));
		verify(schedules).findSchedules(1, true);
	}

	@Test
	void shouldReturnOkAndEmptyArrayForNoMatchesInEitherMode() throws Exception {
		given(schedules.findSchedules(1, false)).willReturn(List.of());
		given(schedules.findSchedules(1, true)).willReturn(List.of());
		for (String flag : new String[] { "false", "true" }) {
			mvc.perform(get("/api/vets/1/schedules").param("availableOnly", flag))
				.andExpect(status().isOk())
				.andExpect(content().json("[]"));
		}
	}

	@Test
	void shouldReturnNotFoundForMissingVetOnLookup() throws Exception {
		given(schedules.findSchedules(99999, false)).willThrow(new ResourceNotFoundException("医生不存在"));
		mvc.perform(get("/api/vets/99999/schedules"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.status").value(404));
	}

	@Test
	void shouldRejectNonNumericVetPathBeforeCallingService() throws Exception {
		mvc.perform(get("/api/vets/invalid/schedules")).andExpect(status().isBadRequest());
		verifyNoInteractions(schedules, scheduleCreation);
	}

	@Test
	void shouldRejectInvalidAvailabilityFlagBeforeCallingService() throws Exception {
		mvc.perform(get("/api/vets/1/schedules").param("availableOnly", "invalid")).andExpect(status().isBadRequest());
		verifyNoInteractions(schedules, scheduleCreation);
	}

	private Schedule schedule(Integer id, LocalDateTime start) {
		Vet vet = new Vet();
		vet.setId(1);
		Schedule schedule = new Schedule();
		schedule.setId(id);
		schedule.setVet(vet);
		schedule.setStartTime(start);
		schedule.setEndTime(start.plusHours(1));
		return schedule;
	}

}
