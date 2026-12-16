package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.samples.petclinic.owner.Pet;
import org.springframework.samples.petclinic.owner.PetRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AppointmentService {

	private final AppointmentRepository appointments;

	private final ScheduleRepository schedules;

	private final PetRepository pets;

	private final Clock clock;

	public AppointmentService(AppointmentRepository appointments, ScheduleRepository schedules, PetRepository pets,
			Clock clock) {
		this.appointments = appointments;
		this.schedules = schedules;
		this.pets = pets;
		this.clock = clock;
	}

	@Transactional
	public Appointment createAppointment(Integer petId, Integer scheduleId) {
		// Caller must supply non-null values; the REST request DTO will be validated with
		// @Valid.
		Pet pet = pets.findById(petId).orElseThrow(() -> new ResourceNotFoundException("宠物不存在"));
		Schedule schedule = schedules.findById(scheduleId).orElseThrow(() -> new ResourceNotFoundException("排班不存在"));
		LocalDateTime now = LocalDateTime.now(clock);
		if (!schedule.getStartTime().isAfter(now)) {
			throw new BusinessConflictException("排班已开始");
		}
		if (appointments.existsBySchedule_IdAndStatus(scheduleId, AppointmentStatus.BOOKED)) {
			throw new BusinessConflictException("排班已被预约");
		}
		// The database generated-column unique index remains the duplicate-booking
		// safeguard.
		Appointment appointment = new Appointment();
		appointment.setSchedule(schedule);
		appointment.setPet(pet);
		appointment.setStatus(AppointmentStatus.BOOKED);
		return appointments.save(appointment);
	}

	@Transactional(readOnly = true)
	public Appointment findAppointment(Integer appointmentId) {
		return appointments.findById(appointmentId).orElseThrow(() -> new ResourceNotFoundException("预约不存在"));

	}

	@Transactional
	public Appointment cancelAppointment(Integer appointmentId) {
		Appointment appointment = appointments.findById(appointmentId)
			.orElseThrow(() -> new ResourceNotFoundException("预约不存在"));

		if (appointment.getStatus() != AppointmentStatus.BOOKED) {
			throw new BusinessConflictException("预约状态必须为已预约");
		}

		LocalDateTime now = LocalDateTime.now(clock);
		if (!now.isBefore(appointment.getSchedule().getStartTime())) {
			throw new BusinessConflictException("排班已开始，不能取消预约");
		}

		int updated = appointments.updateStatusIfCurrent(appointmentId, AppointmentStatus.BOOKED,
				AppointmentStatus.CANCELLED);
		if (updated != 1) {
			throw new BusinessConflictException("更新时状态已经不符合预期");
		}

		return appointments.findById(appointmentId).orElseThrow(() -> new ResourceNotFoundException("预约不存在"));
	}

	@Transactional
	public Appointment completeAppointment(Integer appointmentId) {
		Appointment appointment = appointments.findById(appointmentId)
			.orElseThrow(() -> new ResourceNotFoundException("预约不存在"));
		if (appointment.getStatus() != AppointmentStatus.BOOKED) {
			throw new BusinessConflictException("预约状态必须为已预约");
		}
		LocalDateTime now = LocalDateTime.now(clock);
		if (now.isBefore(appointment.getSchedule().getEndTime())) {
			throw new BusinessConflictException("排班尚未结束，不能完成预约");
		}
		int updated = appointments.updateStatusIfCurrent(appointmentId, AppointmentStatus.BOOKED,
				AppointmentStatus.COMPLETED);
		if (updated != 1) {
			throw new BusinessConflictException("更新时状态已经不符合预期");
		}
		return appointments.findById(appointmentId).orElseThrow(() -> new ResourceNotFoundException("预约不存在"));
	}

}
