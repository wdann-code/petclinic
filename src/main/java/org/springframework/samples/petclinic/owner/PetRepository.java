package org.springframework.samples.petclinic.owner;

import java.util.Optional;

import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

public interface PetRepository extends Repository<Pet, Integer> {

	@Transactional(readOnly = true)
	Optional<Pet> findById(Integer id);

}
