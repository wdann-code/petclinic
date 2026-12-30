package org.springframework.samples.petclinic.vet.experiment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.docker.compose.enabled=false", "spring.datasource.generate-unique-name=true" })
class RedisExperimentIsolationTests {

	@Autowired
	private ApplicationContext context;

	@Test
	void defaultProfileKeepsCaffeineAndDoesNotCreateRedisBeans() {
		assertThat(this.context.getBean(CacheManager.class)).isInstanceOf(CaffeineCacheManager.class);
		assertThat(this.context.getBeansOfType(StringRedisTemplate.class)).isEmpty();
		assertThat(this.context.getBeansOfType(VetPublicProfileService.class)).isEmpty();
	}

}
