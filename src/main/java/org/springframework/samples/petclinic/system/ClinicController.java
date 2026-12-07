package org.springframework.samples.petclinic.system;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class ClinicController {

	@GetMapping("/clinic")
	public String showClinic(Model model) {
		model.addAttribute("clinicName", "Petclinic 宠物诊所");
		model.addAttribute("openingHours", "周一至周五 09:00—18:00");
		model.addAttribute("address", "中环示例街道1号");

		return "clinic";
	}

}
