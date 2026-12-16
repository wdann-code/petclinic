package org.springframework.samples.petclinic.appointment;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AppointmentTimeConfiguration {

	@Bean
	Clock appointmentClock() {
		return Clock.system(ZoneId.of("Asia/Hong_Kong"));
	}

}
