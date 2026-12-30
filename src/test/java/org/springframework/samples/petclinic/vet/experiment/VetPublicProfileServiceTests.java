package org.springframework.samples.petclinic.vet.experiment;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.samples.petclinic.vet.Specialty;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.samples.petclinic.vet.VetRepository;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VetPublicProfileServiceTests {

	private final VetRepository vets = mock(VetRepository.class);

	private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

	@SuppressWarnings("unchecked")
	private final ValueOperations<String, String> values = mock(ValueOperations.class);

	private final JsonMapper json = JsonMapper.builder().build();

	private VetPublicProfileService service;

	@BeforeEach
	void setup() {
		when(this.redis.opsForValue()).thenReturn(this.values);
		this.service = new VetPublicProfileService(this.vets, this.redis, this.json);
	}

	@Test
	void cacheHitReturnsDtoWithoutQueryingRepository() {
		VetPublicProfile expected = new VetPublicProfile(17, "Fictional", "Doctor", List.of("surgery"));
		when(this.values.get("petclinic:day8:vet:public:v1:17")).thenReturn(this.json.writeValueAsString(expected));

		assertThat(this.service.findById(17)).contains(expected);
		verifyNoInteractions(this.vets);
		verify(this.values, never()).set(any(), any(), any(Duration.class));
	}

	@Test
	void cacheMissQueriesRepositoryAndWritesPublicDtoWithTtl() {
		Vet vet = new Vet();
		vet.setId(17);
		vet.setFirstName("Fictional");
		vet.setLastName("Doctor");
		Specialty specialty = new Specialty();
		specialty.setName("surgery");
		vet.addSpecialty(specialty);
		when(this.vets.findById(17)).thenReturn(Optional.of(vet));
		VetPublicProfile expected = new VetPublicProfile(17, "Fictional", "Doctor", List.of("surgery"));

		assertThat(this.service.findById(17)).contains(expected);
		verify(this.vets).findById(17);
		ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
		verify(this.values).set(eq("petclinic:day8:vet:public:v1:17"), stored.capture(), eq(Duration.ofSeconds(60)));
		assertThat(this.json.readValue(stored.getValue(), VetPublicProfile.class)).isEqualTo(expected);
	}

	@Test
	void missingVetReturnsEmptyAndDoesNotCacheNull() {
		when(this.vets.findById(987654)).thenReturn(Optional.empty());

		assertThat(this.service.findById(987654)).isEmpty();
		verify(this.vets).findById(987654);
		verify(this.values, never()).set(any(), any(), any(Duration.class));
	}

	@Test
	void readFailureReturnsDatabaseResultWithoutTryingToWrite() {
		when(this.values.get(any())).thenThrow(new DataAccessResourceFailureException("redis read"));
		when(this.vets.findById(17)).thenReturn(Optional.of(vet()));
		assertThat(this.service.findById(17).orElseThrow().lastName()).isEqualTo("Doctor");
		verify(this.values, never()).set(any(), any(), any(Duration.class));
	}

	@Test
	void writeFailureReturnsDatabaseResult() {
		when(this.vets.findById(17)).thenReturn(Optional.of(vet()));
		doThrow(new DataAccessResourceFailureException("redis write")).when(this.values)
			.set(any(), any(), any(Duration.class));
		assertThat(this.service.findById(17).orElseThrow().lastName()).isEqualTo("Doctor");
	}

	@Test
	void corruptJsonFallsBackAndReplacesValue() {
		when(this.values.get(any())).thenReturn("{broken");
		when(this.vets.findById(17)).thenReturn(Optional.of(vet()));
		assertThat(this.service.findById(17).orElseThrow().lastName()).isEqualTo("Doctor");
		verify(this.values).set(any(), any(), eq(Duration.ofSeconds(60)));
	}

	@Test
	void databaseFailurePropagatesAfterRedisFailure() {
		when(this.values.get(any())).thenThrow(new DataAccessResourceFailureException("redis read"));
		when(this.vets.findById(17)).thenThrow(new DataAccessResourceFailureException("database"));
		assertThatThrownBy(() -> this.service.findById(17)).isInstanceOf(DataAccessResourceFailureException.class)
			.hasMessage("database");
	}

	@Test
	void simulatedDelayedRefillCanRestoreOldValueAfterInvalidation() {
		AtomicReference<String> databaseName = new AtomicReference<>("Doctor");
		AtomicReference<String> cache = new AtomicReference<>();
		when(this.values.get(any())).thenAnswer(call -> cache.get());
		when(this.vets.findById(17)).thenAnswer(call -> {
			Vet snapshot = vet();
			snapshot.setLastName(databaseName.get());
			return Optional.of(snapshot);
		});
		VetPublicProfileCacheInvalidator invalidator = new VetPublicProfileCacheInvalidator(this.redis);
		doAnswer(call -> {
			// Simulate the writer committing and invalidating while a reader holds an old
			// DTO.
			databaseName.set("New");
			invalidator.onChanged(new VetProfileChanged(17));
			cache.set(call.getArgument(1));
			return null;
		}).when(this.values).set(any(), any(), any(Duration.class));
		assertThat(this.service.findById(17).orElseThrow().lastName()).isEqualTo("Doctor");
		assertThat(databaseName.get()).isEqualTo("New");
		verify(this.redis).delete("petclinic:day8:vet:public:v1:17");
		assertThat(this.service.findById(17).orElseThrow().lastName()).isEqualTo("Doctor");
	}

	private Vet vet() {
		Vet vet = new Vet();
		vet.setId(17);
		vet.setFirstName("Fictional");
		vet.setLastName("Doctor");
		return vet;
	}

}
