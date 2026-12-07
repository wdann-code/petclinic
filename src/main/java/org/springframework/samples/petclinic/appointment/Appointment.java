package org.springframework.samples.petclinic.appointment;

import org.springframework.samples.petclinic.model.BaseEntity;
import org.springframework.samples.petclinic.owner.Pet;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;

@Entity
@Table(name = "appointments")
public class Appointment extends BaseEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "pet_id", nullable = false)
	private Pet pet;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "schedule_id", nullable = false)
	private Schedule schedule;

	@Column(name = "status", nullable = false, length = 20)
	@NotNull
	@Enumerated(EnumType.STRING)
	private AppointmentStatus status;

	@Column(name = "active_schedule_id", insertable = false, updatable = false)
	private Integer activeScheduleId;

	public void setPet(Pet pet) {
		this.pet = pet;
	}

	public Pet getPet() {
		return this.pet;
	}

	public void setSchedule(Schedule schedule) {
		this.schedule = schedule;
	}

	public Schedule getSchedule() {
		return this.schedule;
	}

	public void setStatus(AppointmentStatus status) {
		this.status = status;
	}

	public AppointmentStatus getStatus() {
		return this.status;
	}

	public Integer getActiveScheduleId() {
		return this.activeScheduleId;
	}

}
