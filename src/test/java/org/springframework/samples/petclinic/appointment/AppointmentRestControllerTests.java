package org.springframework.samples.petclinic.appointment;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.samples.petclinic.owner.Pet;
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

@WebMvcTest(AppointmentRestController.class)
class AppointmentRestControllerTests {

	private static final String REQUEST = """
			{"petId":1,"scheduleId":10}
			""";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private AppointmentService appointments;

	@Test
	void shouldReturnCreatedAppointmentDtoWithoutEntitiesOrGeneratedColumn() throws Exception {
		Pet pet = new Pet();
		pet.setId(1);
		Schedule schedule = new Schedule();
		schedule.setId(10);
		Appointment saved = new Appointment();
		saved.setId(42);
		saved.setPet(pet);
		saved.setSchedule(schedule);
		saved.setStatus(AppointmentStatus.BOOKED);
		given(appointments.createAppointment(1, 10)).willReturn(saved);
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isCreated())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$", aMapWithSize(4)))
			.andExpect(jsonPath("$.id").value(42))
			.andExpect(jsonPath("$.petId").value(1))
			.andExpect(jsonPath("$.scheduleId").value(10))
			.andExpect(jsonPath("$.status").value("BOOKED"))
			.andExpect(jsonPath("$.pet").doesNotExist())
			.andExpect(jsonPath("$.schedule").doesNotExist())
			.andExpect(jsonPath("$.activeScheduleId").doesNotExist());
		verify(appointments).createAppointment(1, 10);
	}

	@Test
	void shouldRejectMissingRequiredFields() throws Exception {
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors.petId").exists())
			.andExpect(jsonPath("$.errors.scheduleId").exists());
		verifyNoInteractions(appointments);
	}

	@Test
	void shouldRejectNonPositiveIds() throws Exception {
		for (String body : new String[] { "{\"petId\":0,\"scheduleId\":10}", "{\"petId\":-1,\"scheduleId\":10}",
				"{\"petId\":1,\"scheduleId\":0}", "{\"petId\":1,\"scheduleId\":-1}" }) {
			mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(appointments);
	}

	@Test
	void shouldRejectMalformedJsonAndInvalidIdTypes() throws Exception {
		for (String body : new String[] { "{", "{\"petId\":\"invalid\",\"scheduleId\":10}" }) {
			mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isBadRequest());
		}
		verifyNoInteractions(appointments);
	}

	@Test
	void shouldReturnNotFoundForMissingPet() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(new ResourceNotFoundException("宠物不存在"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("宠物不存在"));
	}

	@Test
	void shouldReturnNotFoundForMissingSchedule() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(new ResourceNotFoundException("排班不存在"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("排班不存在"));
	}

	@Test
	void shouldReturnConflictForBookedSchedule() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(new BusinessConflictException("排班已被预约"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.status").value(409));
	}

	@Test
	void shouldReturnConflictForStartedSchedule() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(new BusinessConflictException("排班已开始"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value("排班已开始"));
	}

	@Test
	void shouldReturnDtoForEachAppointmentStatus() throws Exception {
		for (AppointmentStatus state : AppointmentStatus.values()) {
			Pet pet = new Pet();
			pet.setId(1);
			Schedule schedule = new Schedule();
			schedule.setId(10);
			Appointment appointment = new Appointment();
			appointment.setId(42);
			appointment.setPet(pet);
			appointment.setSchedule(schedule);
			appointment.setStatus(state);
			given(appointments.findAppointment(42)).willReturn(appointment);
			mvc.perform(get("/api/appointments/42"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$", aMapWithSize(4)))
				.andExpect(jsonPath("$.id").value(42))
				.andExpect(jsonPath("$.petId").value(1))
				.andExpect(jsonPath("$.scheduleId").value(10))
				.andExpect(jsonPath("$.status").value(state.name()));
		}
	}

	@Test
	void shouldReturnNotFoundForMissingAppointment() throws Exception {
		given(appointments.findAppointment(42)).willThrow(new ResourceNotFoundException("预约不存在"));
		mvc.perform(get("/api/appointments/42"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.status").value(404));
	}

	@Test
	void shouldRejectNonNumericAppointmentId() throws Exception {
		mvc.perform(get("/api/appointments/invalid")).andExpect(status().isBadRequest());
		verifyNoInteractions(appointments);
	}

	@Test
	void shouldReturnCancelledDto() throws Exception {
		given(appointments.cancelAppointment(42)).willReturn(appointment(AppointmentStatus.CANCELLED));
		mvc.perform(post("/api/appointments/42/cancel"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", aMapWithSize(4)))
			.andExpect(jsonPath("$.id").value(42))
			.andExpect(jsonPath("$.petId").value(1))
			.andExpect(jsonPath("$.scheduleId").value(10))
			.andExpect(jsonPath("$.status").value("CANCELLED"));
		verify(appointments).cancelAppointment(42);
	}

	@Test
	void shouldReturnCompletedDto() throws Exception {
		given(appointments.completeAppointment(42)).willReturn(appointment(AppointmentStatus.COMPLETED));
		mvc.perform(post("/api/appointments/42/complete"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", aMapWithSize(4)))
			.andExpect(jsonPath("$.status").value("COMPLETED"));
		verify(appointments).completeAppointment(42);
	}

	@Test
	void shouldReturnNotFoundForBothTransitions() throws Exception {
		given(appointments.cancelAppointment(42)).willThrow(new ResourceNotFoundException("预约不存在"));
		given(appointments.completeAppointment(42)).willThrow(new ResourceNotFoundException("预约不存在"));
		for (String action : new String[] { "cancel", "complete" }) {
			mvc.perform(post("/api/appointments/42/" + action)).andExpect(status().isNotFound());
		}
	}

	@Test
	void shouldReturnConflictForIllegalStatesOnBothTransitions() throws Exception {
		given(appointments.cancelAppointment(42)).willThrow(new BusinessConflictException("状态错误"));
		given(appointments.completeAppointment(42)).willThrow(new BusinessConflictException("状态错误"));
		for (String action : new String[] { "cancel", "complete" }) {
			mvc.perform(post("/api/appointments/42/" + action)).andExpect(status().isConflict());
		}
	}

	@Test
	void shouldReturnConflictForTimeRulesOnBothTransitions() throws Exception {
		given(appointments.cancelAppointment(42)).willThrow(new BusinessConflictException("已开始"));
		given(appointments.completeAppointment(42)).willThrow(new BusinessConflictException("未结束"));
		for (String action : new String[] { "cancel", "complete" }) {
			mvc.perform(post("/api/appointments/42/" + action)).andExpect(status().isConflict());
		}
	}

	@Test
	void shouldRejectNonNumericIdsOnBothTransitions() throws Exception {
		for (String action : new String[] { "cancel", "complete" }) {
			mvc.perform(post("/api/appointments/invalid/" + action)).andExpect(status().isBadRequest());
		}
		verifyNoInteractions(appointments);
	}

	@Test
	void shouldMapOnlyTheActiveScheduleDuplicateKeyToConflict() throws Exception {
		for (String key : new String[] { "active_schedule_id", "appointments.active_schedule_id" }) {
			willThrow(integrityError(1062, key)).given(appointments).createAppointment(1, 10);
			mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value("排班已被预约"));
		}
	}

	@Test
	void shouldNotMislabelOtherDuplicateKeysAsBookingConflicts() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(integrityError(1062, "other_unique_key"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.detail").value("数据写入失败"));
	}

	@Test
	void shouldNotMislabelForeignKeysAsBookingConflicts() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(integrityError(1452, "appointments_ibfk_1"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isInternalServerError());
	}

	@Test
	void shouldNotExposeUnknownIntegrityErrorDetails() throws Exception {
		given(appointments.createAppointment(1, 10)).willThrow(new DataIntegrityViolationException("internal SQL"));
		mvc.perform(post("/api/appointments").contentType(MediaType.APPLICATION_JSON).content(REQUEST))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.detail").value("数据写入失败"));
	}

	private DataIntegrityViolationException integrityError(int code, String key) {
		return new DataIntegrityViolationException("write failed", new ConstraintViolationException("constraint failed",
				new SQLException("database detail", "23000", code), key));
	}

	private Appointment appointment(AppointmentStatus state) {
		Pet pet = new Pet();
		pet.setId(1);
		Schedule schedule = new Schedule();
		schedule.setId(10);
		Appointment appointment = new Appointment();
		appointment.setId(42);
		appointment.setPet(pet);
		appointment.setSchedule(schedule);
		appointment.setStatus(state);
		return appointment;
	}

}
