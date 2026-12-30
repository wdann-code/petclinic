package org.springframework.samples.petclinic.vet.experiment;

import java.util.List;

public record VetPublicProfile(Integer id, String firstName, String lastName, List<String> specialties) {
}
