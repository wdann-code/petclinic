package org.springframework.samples.petclinic.appointment;

import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ScheduleRestController {

	private final ScheduleService schedules;

	private final ScheduleRetryService scheduleCreation;

	public ScheduleRestController(ScheduleService schedules, ScheduleRetryService scheduleCreation) {
		this.schedules = schedules;
		this.scheduleCreation = scheduleCreation;
	}

	@PostMapping("/api/schedules")
	public ResponseEntity<ScheduleDto> createSchedule(@Valid @RequestBody CreateScheduleRequest request) {

		// 1. 创建排班记录并保存
		Schedule schedule = scheduleCreation.createSchedule(request.vetId(), request.startTime(), request.endTime());
		ScheduleDto dto = new ScheduleDto(schedule.getId(), schedule.getVet().getId(), schedule.getStartTime(),
				schedule.getEndTime());
		// 3. 返回201
		return ResponseEntity.status(HttpStatus.CREATED).body(dto);
	}

	@GetMapping("/api/vets/{id}/schedules")
	public ResponseEntity<List<ScheduleDto>> getSchedules(@PathVariable("id") Integer vetId,
			@RequestParam(defaultValue = "false") boolean availableOnly) {
		List<Schedule> scheduleList = schedules.findSchedules(vetId, availableOnly);
		List<ScheduleDto> dtoList = new ArrayList<>();
		for (Schedule schedule : scheduleList) {
			ScheduleDto dto = new ScheduleDto(schedule.getId(), schedule.getVet().getId(), schedule.getStartTime(),
					schedule.getEndTime());
			dtoList.add(dto);
		}
		// ok时设置Httpstatus.ok的快捷写法 200OK
		return ResponseEntity.ok(dtoList);

	}

}
