package org.springframework.samples.petclinic.vet.experiment;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.docker.compose.enabled=false", "spring.datasource.generate-unique-name=true" })
@ActiveProfiles("redis-experiment")
@EnabledIfSystemProperty(named = "petclinic.redis.connection-test", matches = "true")
class RedisExperimentConnectionTests {

	@Autowired
	private StringRedisTemplate redis;

	@Autowired
	private CacheManager cacheManager;

	@Test
	void writesReadsAndObservesTtlOnAnIsolatedKey() {
		assertThat(this.cacheManager).isInstanceOf(CaffeineCacheManager.class);
		String key = "petclinic:day8:connection-test:" + UUID.randomUUID();
		boolean created = false;
		try {
			created = Boolean.TRUE
				.equals(this.redis.opsForValue().setIfAbsent(key, "fictional", Duration.ofSeconds(60)));
			assertThat(created).isTrue();
			assertThat(this.redis.opsForValue().get(key)).isEqualTo("fictional");
			Long ttl = this.redis.getExpire(key, TimeUnit.SECONDS);
			assertThat(ttl).isNotNull().isBetween(1L, 60L);
			System.out.println("DAY8_REDIS_CONNECTION set=success get=fictional ttl_seconds=" + ttl);
		}
		finally {
			if (created) {
				this.redis.delete(key);
			}
		}
	}

}
