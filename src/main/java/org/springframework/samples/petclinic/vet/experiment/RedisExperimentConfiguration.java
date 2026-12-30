package org.springframework.samples.petclinic.vet.experiment;

import java.time.Duration;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration(proxyBeanMethods = false)
@Profile("redis-experiment")
class RedisExperimentConfiguration {

	@Bean
	LettuceConnectionFactory experimentRedisConnectionFactory(@Value("${PETCLINIC_REDIS_HOST:127.0.0.1}") String host,
			@Value("${PETCLINIC_REDIS_PORT:6379}") int port, @Value("${PETCLINIC_REDIS_USERNAME:}") String username,
			@Value("${PETCLINIC_REDIS_PASSWORD:}") String password,
			@Value("${petclinic.redis.connect-timeout:500ms}") Duration connectTimeout,
			@Value("${petclinic.redis.command-timeout:500ms}") Duration commandTimeout) {
		RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(host, port);
		if (!username.isBlank()) {
			configuration.setUsername(username);
		}
		if (!password.isEmpty()) {
			configuration.setPassword(RedisPassword.of(password));
		}
		if (connectTimeout.isZero() || connectTimeout.isNegative() || commandTimeout.isZero()
				|| commandTimeout.isNegative()) {
			throw new IllegalArgumentException("Redis timeouts must be positive");
		}
		ClientOptions options = ClientOptions.builder()
			.socketOptions(SocketOptions.builder().connectTimeout(connectTimeout).build())
			.build();
		LettuceClientConfiguration client = LettuceClientConfiguration.builder()
			.commandTimeout(commandTimeout)
			.clientOptions(options)
			.build();
		return new LettuceConnectionFactory(configuration, client);
	}

	@Bean
	StringRedisTemplate experimentStringRedisTemplate(LettuceConnectionFactory connectionFactory) {
		return new StringRedisTemplate(connectionFactory);
	}

}
