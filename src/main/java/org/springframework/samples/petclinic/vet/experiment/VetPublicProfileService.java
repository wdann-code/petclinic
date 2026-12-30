package org.springframework.samples.petclinic.vet.experiment;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import tools.jackson.core.JacksonException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.samples.petclinic.vet.Specialty;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("redis-experiment")
public class VetPublicProfileService {

	private static final Logger log = LoggerFactory.getLogger(VetPublicProfileService.class);

	private static final String KEY_PREFIX = "petclinic:day8:vet:public:v1:";

	private static final Duration TTL = Duration.ofSeconds(60);

	private final VetRepository vets;

	private final StringRedisTemplate redis;

	private final JsonMapper json;

	public VetPublicProfileService(VetRepository vets, StringRedisTemplate redis, JsonMapper json) {
		this.vets = vets;
		this.redis = redis;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public Optional<VetPublicProfile> findById(Integer id) {
		String key = KEY_PREFIX + id;
		String cacheJson = null;
		boolean redisReadable = true;
		try {
			cacheJson = redis.opsForValue().get(key);
		}
		catch (DataAccessException ex) {
			redisReadable = false;
			log.warn("Vet profile cache read failed; querying database", ex);
		}
		if (cacheJson != null) {
			try {
				VetPublicProfile cached = json.readValue(cacheJson, VetPublicProfile.class);
				if (cached == null || !id.equals(cached.id()) || cached.firstName() == null || cached.lastName() == null
						|| cached.specialties() == null) {
					throw new IllegalArgumentException("Invalid cached profile");
				}
				return Optional.of(cached);
			}
			catch (JacksonException | IllegalArgumentException ex) {
				log.warn("Invalid vet profile cache value; querying database", ex);
			}
		}
		Optional<Vet> vet = vets.findById(id);
		if (vet.isEmpty()) {
			return Optional.empty();
		}
		Vet foundVet = vet.get();
		List<String> specialties = foundVet.getSpecialties().stream().map(Specialty::getName).toList();
		VetPublicProfile dto = new VetPublicProfile(id, foundVet.getFirstName(), foundVet.getLastName(), specialties);
		if (redisReadable) {
			try {
				redis.opsForValue().set(key, json.writeValueAsString(dto), TTL);
			}
			catch (DataAccessException ex) {
				log.warn("Vet profile cache write failed; returning database result", ex);
			}
		}
		return Optional.of(dto);
	}

}
