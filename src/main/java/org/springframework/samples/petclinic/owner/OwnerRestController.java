package org.springframework.samples.petclinic.owner;

import java.util.Optional;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OwnerRestController {

	private final OwnerRepository owners;

	public OwnerRestController(OwnerRepository owners) {
		this.owners = owners;
	}

	@GetMapping("/api/owners/{id}")
	public ResponseEntity<OwnerDto> getOwner(@PathVariable("id") Integer id) {
		Optional<Owner> result = owners.findById(id);
		if (result.isEmpty()) {
			return ResponseEntity.notFound().build();
		}
		Owner owner = result.get();
		OwnerDto dto = new OwnerDto(owner.getId(), owner.getFirstName(), owner.getLastName(), owner.getAddress(),
				owner.getCity(), owner.getTelephone());
		return ResponseEntity.ok(dto);
	}

}
