package org.springframework.samples.petclinic.vet.experiment;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.samples.petclinic.vet.Vet;
import org.springframework.samples.petclinic.vet.VetRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.docker.compose.enabled=false", "petclinic.testcontainers.enabled=false",
				"spring.sql.init.mode=never", "spring.jpa.hibernate.ddl-auto=none",
				"spring.jpa.properties.hibernate.generate_statistics=true",
				"spring.jpa.properties.hibernate.cache.use_second_level_cache=false" })
@ActiveProfiles("redis-experiment")
@EnabledIfSystemProperty(named = "petclinic.redis.integration-test", matches = "true")
class VetPublicProfileIntegrationTests {

	private static final String PREFIX = "petclinic:day8:vet:public:v1:";

	@Autowired
	private VetPublicProfileService service;

	@MockitoSpyBean
	private VetRepository vets;

	@MockitoSpyBean
	private StringRedisTemplate redis;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private CacheManager cacheManager;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ApplicationEventPublisher publisher;

	@Test
	void comparesUncachedColdWarmExpiredAndMissingAcrossSeparateTransactions() throws Exception {
		List<Integer> vetIds = new ArrayList<>();
		List<String> ownedKeys = new ArrayList<>();
		Integer specialtyId = null;
		try {
			ValueOperations<String, String> actualValues = this.redis.opsForValue();
			ValueOperations<String, String> observedValues = spy(actualValues);
			AtomicInteger hits = new AtomicInteger();
			AtomicInteger misses = new AtomicInteger();
			doAnswer(invocation -> {
				String value = actualValues.get(invocation.getArgument(0));
				if (value == null) {
					misses.incrementAndGet();
				}
				else {
					hits.incrementAndGet();
				}
				return value;
			}).when(observedValues).get(any());
			doReturn(observedValues).when(this.redis).opsForValue();
			String databaseVersion = this.jdbc
				.execute((ConnectionCallback<String>) connection -> connection.getMetaData().getDatabaseProductName()
						+ " " + connection.getMetaData().getDatabaseProductVersion());
			String expectedDatabase = System.getProperty("DAY8_EXPECT_DATABASE", "");
			if (!expectedDatabase.isBlank()) {
				assertThat(databaseVersion).startsWith(expectedDatabase + " ");
			}
			String suffix = UUID.randomUUID().toString().substring(0, 8);
			int id1 = insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day8", "A" + suffix);
			vetIds.add(id1);
			int id2 = insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day8", "B" + suffix);
			vetIds.add(id2);
			specialtyId = insert("INSERT INTO specialties (name) VALUES (?)", "Day8-" + suffix);
			this.jdbc.update("INSERT INTO vet_specialties (vet_id, specialty_id) VALUES (?, ?)", id1, specialtyId);
			int missingId = -1 - (int) (System.nanoTime() & 0x3fffffff);
			for (int id : List.of(id1, id2, missingId)) {
				String key = PREFIX + id;
				assertThat(this.redis.hasKey(key)).as("fixture key must be absent").isFalse();
			}
			assertThat(this.cacheManager).isInstanceOf(CaffeineCacheManager.class);
			Statistics stats = this.entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

			clearInvocations(this.vets);
			stats.clear();
			Vet baseline = this.vets.findById(id1).orElseThrow();
			VetPublicProfile expected = new VetPublicProfile(id1, baseline.getFirstName(), baseline.getLastName(),
					baseline.getSpecialties().stream().map(s -> s.getName()).toList());
			long baselineSql = stats.getPrepareStatementCount();
			verify(this.vets).findById(id1);

			clearInvocations(this.vets);
			stats.clear();
			Optional<VetPublicProfile> cold = this.service.findById(id1);
			ownedKeys.add(PREFIX + id1);
			assertThat(cold).contains(expected);
			long coldSql = stats.getPrepareStatementCount();
			verify(this.vets).findById(id1);
			Long ttl = this.redis.getExpire(PREFIX + id1, TimeUnit.SECONDS);
			assertThat(ttl).isNotNull().isBetween(1L, 60L);

			clearInvocations(this.vets);
			stats.clear();
			assertThat(this.service.findById(id1)).contains(expected);
			long warmSql = stats.getPrepareStatementCount();
			verifyNoInteractions(this.vets);
			assertThat(warmSql).isZero();

			clearInvocations(this.vets);
			stats.clear();
			Optional<VetPublicProfile> second = this.service.findById(id2);
			ownedKeys.add(PREFIX + id2);
			assertThat(second).hasValueSatisfying(dto -> {
				assertThat(dto.id()).isEqualTo(id2);
				assertThat(dto.lastName()).isEqualTo("B" + suffix);
			});
			long secondIdSql = stats.getPrepareStatementCount();
			verify(this.vets).findById(id2);
			assertThat(this.redis.hasKey(PREFIX + id1)).isTrue();
			assertThat(this.redis.hasKey(PREFIX + id2)).isTrue();

			assertThat(this.redis.expire(PREFIX + id1, Duration.ofSeconds(2))).isTrue();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (Boolean.TRUE.equals(this.redis.hasKey(PREFIX + id1)) && System.nanoTime() < deadline) {
				Thread.sleep(100);
			}
			assertThat(this.redis.hasKey(PREFIX + id1)).isFalse();
			clearInvocations(this.vets);
			stats.clear();
			assertThat(this.service.findById(id1)).contains(expected);
			long expiredSql = stats.getPrepareStatementCount();
			verify(this.vets).findById(id1);
			assertThat(this.redis.getExpire(PREFIX + id1, TimeUnit.SECONDS)).isBetween(1L, 60L);

			clearInvocations(this.vets);
			stats.clear();
			assertThat(this.service.findById(missingId)).isEqualTo(Optional.empty());
			assertThat(this.service.findById(missingId)).isEqualTo(Optional.empty());
			long missingSql = stats.getPrepareStatementCount();
			verify(this.vets, org.mockito.Mockito.times(2)).findById(missingId);
			assertThat(this.redis.hasKey(PREFIX + missingId)).isFalse();
			assertThat(baselineSql).isPositive();
			assertThat(coldSql).isPositive();
			assertThat(secondIdSql).isPositive();
			assertThat(expiredSql).isPositive();
			assertThat(missingSql).isPositive();
			assertThat(hits.get()).isEqualTo(1);
			assertThat(misses.get()).isEqualTo(5);
			System.out.println("DAY8_DATABASE=" + databaseVersion);
			System.out.printf(
					"DAY8_RESULTS baseline_sql=%d cold_sql=%d warm_sql=%d second_id_sql=%d "
							+ "expired_sql=%d missing_two_calls_sql=%d ttl_seconds=%d hits=%d misses=%d%n",
					baselineSql, coldSql, warmSql, secondIdSql, expiredSql, missingSql, ttl, hits.get(), misses.get());
		}
		finally {
			try {
				for (String key : ownedKeys) {
					this.redis.delete(key);
					assertThat(this.redis.hasKey(key)).isFalse();
				}
			}
			finally {
				for (Integer id : vetIds) {
					this.jdbc.update("DELETE FROM vet_specialties WHERE vet_id = ?", id);
					this.jdbc.update("DELETE FROM vets WHERE id = ?", id);
					assertThat(this.jdbc.queryForObject("SELECT COUNT(*) FROM vets WHERE id = ?", Integer.class, id))
						.isZero();
				}
				if (specialtyId != null) {
					this.jdbc.update("DELETE FROM specialties WHERE id = ?", specialtyId);
					assertThat(this.jdbc.queryForObject("SELECT COUNT(*) FROM specialties WHERE id = ?", Integer.class,
							specialtyId))
						.isZero();
				}
			}
			System.out.println("DAY8_CLEANUP checked=true");
		}
	}

	// Day 9 learner exercise: complete the TODOs before removing @Disabled.
	@Test
	void returnsStaleProfileAfterDatabaseUpdateCommits() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		String oldLastName = "Old-" + suffix;
		String newLastName = "New-" + suffix;

		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);

		Integer vetId = null;
		String ownedKey = null;

		try {
			// 1. 创建测试专用医生。
			// 当前测试没有外层事务，execute 正常返回时事务已经提交。
			vetId = transaction.execute(
					status -> insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day9", oldLastName));

			assertThat(vetId).isNotNull();

			// Lambda 中使用的局部变量需要保持不变，因此另存为 id。
			final int id = vetId;
			String key = PREFIX + id;

			// 确认没有已有缓存，之后只清理本次拥有的 Key。
			assertThat(this.redis.hasKey(key)).isFalse();
			ownedKey = key;

			// 2. 第一次查询读取数据库旧值，并由 service 写入 Redis。
			VetPublicProfile first = this.service.findById(id).orElseThrow();

			assertThat(first.lastName()).isEqualTo(oldLastName);
			assertThat(this.redis.hasKey(key)).isTrue();

			// 3. 在独立的写事务中更新数据库。
			// 这里故意不操作 Redis，以复现当前缺少失效逻辑的行为。
			transaction.executeWithoutResult(status -> {
				int updated = this.jdbc.update("UPDATE vets SET last_name = ? WHERE id = ?", newLastName, id);

				assertThat(updated).isEqualTo(1);
			});
			// 执行到这里，更新事务已经提交。

			// 4. 写事务结束后，另开事务直接查数据库核实新值。
			String databaseLastName = transaction.execute(
					status -> this.jdbc.queryForObject("SELECT last_name FROM vets WHERE id = ?", String.class, id));

			assertThat(databaseLastName).isEqualTo(newLastName);

			// 5. 只观察接下来这次查询是否调用 Repository。
			clearInvocations(this.vets);

			VetPublicProfile cached = this.service.findById(id).orElseThrow();

			// 数据库已经是新值，但服务仍返回缓存里的旧值。
			assertThat(cached.lastName()).isEqualTo(oldLastName);
			assertThat(cached.lastName()).isNotEqualTo(databaseLastName);

			// 证明这次命中缓存，没有通过 Repository 回源。
			verifyNoInteractions(this.vets);
		}
		finally {
			try {
				// 只删除本次测试拥有的缓存 Key。
				if (ownedKey != null) {
					this.redis.delete(ownedKey);
					assertThat(this.redis.hasKey(ownedKey)).isFalse();
				}
			}
			finally {
				// 即使 Redis 清理失败，也继续清理数据库。
				if (vetId != null) {
					final int id = vetId;

					transaction.executeWithoutResult(status -> {
						this.jdbc.update("DELETE FROM vets WHERE id = ?", id);
					});

					Integer remaining = this.jdbc.queryForObject("SELECT COUNT(*) FROM vets WHERE id = ?",
							Integer.class, id);

					assertThat(remaining).isZero();
				}
			}
		}
	}

	@Test
	void invalidatesProfileAfterDatabaseCommit() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		String oldLastName = "Old-" + suffix;
		String newLastName = "New-" + suffix;

		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);

		Integer vetId = null;
		String ownedKey = null;

		try {
			// 1. 创建测试专用医生。
			// 当前测试没有外层事务，execute 正常返回时事务已经提交。
			vetId = transaction.execute(
					status -> insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day9", oldLastName));

			assertThat(vetId).isNotNull();

			// Lambda 中使用的局部变量需要保持不变，因此另存为 id。
			final int id = vetId;
			String key = PREFIX + id;

			// 确认没有已有缓存，之后只清理本次拥有的 Key。
			assertThat(this.redis.hasKey(key)).isFalse();
			ownedKey = key;

			// 2. 第一次查询读取数据库旧值，并由 service 写入 Redis。
			VetPublicProfile first = this.service.findById(id).orElseThrow();

			assertThat(first.lastName()).isEqualTo(oldLastName);
			assertThat(this.redis.hasKey(key)).isTrue();

			// 3. 在独立的写事务中更新数据库。
			// 这里故意不操作 Redis，以复现当前缺少失效逻辑的行为。
			transaction.executeWithoutResult(status -> {
				int updated = this.jdbc.update("UPDATE vets SET last_name = ? WHERE id = ?", newLastName, id);

				assertThat(updated).isEqualTo(1);

				this.publisher.publishEvent(new VetProfileChanged(id));

				assertThat(this.redis.hasKey(key)).isTrue();
			});
			// 执行到这里，更新事务已经提交。
			// 必须在再次调用 service 前检查，否则 service 会重新填充缓存。
			assertThat(this.redis.hasKey(key)).isFalse();

			// 4. 写事务结束后，另开事务直接查数据库核实新值。
			String databaseLastName = transaction.execute(
					status -> this.jdbc.queryForObject("SELECT last_name FROM vets WHERE id = ?", String.class, id));

			assertThat(databaseLastName).isEqualTo(newLastName);

			clearInvocations(this.vets);

			VetPublicProfile refreshed = this.service.findById(id).orElseThrow();

			assertThat(refreshed.lastName()).isEqualTo(newLastName);
			assertThat(refreshed.lastName()).isEqualTo(databaseLastName);

			verify(this.vets).findById(id);

			// 回源后重新写入程序
			assertThat(this.redis.hasKey(key)).isTrue();

		}
		finally {
			try {
				// 只删除本次测试拥有的缓存 Key。
				if (ownedKey != null) {
					this.redis.delete(ownedKey);
					assertThat(this.redis.hasKey(ownedKey)).isFalse();
				}
			}
			finally {
				// 即使 Redis 清理失败，也继续清理数据库。
				if (vetId != null) {
					final int id = vetId;

					transaction.executeWithoutResult(status -> {
						this.jdbc.update("DELETE FROM vets WHERE id = ?", id);
					});

					Integer remaining = this.jdbc.queryForObject("SELECT COUNT(*) FROM vets WHERE id = ?",
							Integer.class, id);

					assertThat(remaining).isZero();
				}
			}
		}
	}

	@Test
	void keepsCachedProfileWhenDatabaseUpdateRollsBack() {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		String oldLastName = "Old-" + suffix;
		String newLastName = "New-" + suffix;

		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);

		Integer vetId = null;
		String ownedKey = null;

		try {
			// 1. 创建测试专用医生。
			// 当前测试没有外层事务，execute 正常返回时事务已经提交。
			vetId = transaction.execute(
					status -> insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day9", oldLastName));

			assertThat(vetId).isNotNull();

			// Lambda 中使用的局部变量需要保持不变，因此另存为 id。
			final int id = vetId;
			String key = PREFIX + id;

			// 确认没有已有缓存，之后只清理本次拥有的 Key。
			assertThat(this.redis.hasKey(key)).isFalse();
			ownedKey = key;

			// 2. 第一次查询读取数据库旧值，并由 service 写入 Redis。
			VetPublicProfile first = this.service.findById(id).orElseThrow();

			assertThat(first.lastName()).isEqualTo(oldLastName);
			assertThat(this.redis.hasKey(key)).isTrue();

			// 3. 更新数据库并发布事件，然后故意抛异常触发回滚。
			clearInvocations(this.redis);

			assertThatThrownBy(() -> {
				transaction.executeWithoutResult(status -> {
					int updated = this.jdbc.update("UPDATE vets SET last_name = ? WHERE id = ?", newLastName, id);

					assertThat(updated).isEqualTo(1);

					this.publisher.publishEvent(new VetProfileChanged(id));

					// 还没有提交，缓存仍然存在。
					assertThat(this.redis.hasKey(key)).isTrue();

					throw new IllegalStateException("day9-forced-rollback");
				});
			}).isInstanceOf(IllegalStateException.class).hasMessage("day9-forced-rollback");

			// executeWithoutResult 抛出异常前，已经完成事务回滚。
			// AFTER_COMMIT 监听器不应执行缓存删除。
			assertThat(this.redis.hasKey(key)).isTrue();

			org.mockito.Mockito.verify(this.redis, org.mockito.Mockito.never()).delete(key);

			// 4. 回滚结束后，另开事务核实数据库仍然是旧值。
			String databaseLastName = transaction.execute(
					status -> this.jdbc.queryForObject("SELECT last_name FROM vets WHERE id = ?", String.class, id));

			assertThat(databaseLastName).isEqualTo(oldLastName);

			// 5. 再次查询服务，应命中保留下来的旧缓存。
			clearInvocations(this.vets);

			VetPublicProfile cached = this.service.findById(id).orElseThrow();

			assertThat(cached.lastName()).isEqualTo(oldLastName);
			assertThat(cached.lastName()).isEqualTo(databaseLastName);

			verifyNoInteractions(this.vets);

		}
		finally {
			try {
				// 只删除本次测试拥有的缓存 Key。
				if (ownedKey != null) {
					this.redis.delete(ownedKey);
					assertThat(this.redis.hasKey(ownedKey)).isFalse();
				}
			}
			finally {
				// 即使 Redis 清理失败，也继续清理数据库。
				if (vetId != null) {
					final int id = vetId;

					transaction.executeWithoutResult(status -> {
						this.jdbc.update("DELETE FROM vets WHERE id = ?", id);
					});

					Integer remaining = this.jdbc.queryForObject("SELECT COUNT(*) FROM vets WHERE id = ?",
							Integer.class, id);

					assertThat(remaining).isZero();
				}
			}
		}
	}

	@Test
	void staleReadCanRefillCacheAfterCommittedInvalidation() throws Exception {
		String suffix = UUID.randomUUID().toString().substring(0, 8);
		String oldLastName = "Old-" + suffix;
		String newLastName = "New-" + suffix;
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		transaction.setTimeout(10);
		CountDownLatch readyToFill = new CountDownLatch(1);
		CountDownLatch allowFill = new CountDownLatch(1);
		AtomicBoolean pauseFirstFill = new AtomicBoolean(true);
		ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
			Thread thread = new Thread(task, "day9-stale-cache-reader");
			thread.setDaemon(true);
			return thread;
		});
		Integer vetId = null;
		String ownedKey = null;
		Future<Optional<VetPublicProfile>> reader = null;
		try {
			String database = this.jdbc
				.execute((ConnectionCallback<String>) connection -> connection.getMetaData().getDatabaseProductName());
			assertThat(database).as("this race experiment requires real MySQL").isEqualTo("MySQL");
			vetId = transaction.execute(
					status -> insert("INSERT INTO vets (first_name, last_name) VALUES (?, ?)", "Day9", oldLastName));
			assertThat(vetId).isNotNull();
			final int id = vetId;
			String key = PREFIX + id;
			assertThat(this.redis.hasKey(key)).isFalse();
			ownedKey = key;

			// A has already built and serialized its DTO when this SET is intercepted.
			// The wrapper controls timing; the original operations still access real
			// Redis.
			ValueOperations<String, String> actualValues = this.redis.opsForValue();
			ValueOperations<String, String> observedValues = spy(actualValues);
			doAnswer(invocation -> {
				if (pauseFirstFill.compareAndSet(true, false)) {
					readyToFill.countDown();
					try {
						if (!allowFill.await(30, TimeUnit.SECONDS)) {
							throw new IllegalStateException("Timed out waiting to release stale cache fill");
						}
					}
					catch (InterruptedException exception) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException("Stale cache reader interrupted", exception);
					}
				}
				actualValues.set(invocation.getArgument(0), invocation.getArgument(1),
						invocation.getArgument(2, Duration.class));
				return null;
			}).when(observedValues).set(eq(key), anyString(), any(Duration.class));
			doReturn(observedValues).when(this.redis).opsForValue();

			reader = executor.submit(() -> this.service.findById(id));
			assertThat(readyToFill.await(15, TimeUnit.SECONDS)).as("reader reached SET before writer starts").isTrue();
			assertThat(this.redis.hasKey(key)).isFalse();

			// B commits New and invokes the real AFTER_COMMIT listener while A waits.
			clearInvocations(this.redis);
			transaction.executeWithoutResult(status -> {
				assertThat(this.jdbc.update("UPDATE vets SET last_name = ? WHERE id = ?", newLastName, id))
					.isEqualTo(1);
				this.publisher.publishEvent(new VetProfileChanged(id));
			});
			verify(this.redis).delete(key);
			assertThat(this.redis.hasKey(key)).isFalse();
			String committedName = transaction.execute(
					status -> this.jdbc.queryForObject("SELECT last_name FROM vets WHERE id = ?", String.class, id));
			assertThat(committedName).isEqualTo(newLastName);

			// A now writes the Old value it captured before B committed.
			allowFill.countDown();
			VetPublicProfile stale = reader.get(15, TimeUnit.SECONDS).orElseThrow();
			assertThat(stale.lastName()).isEqualTo(oldLastName);
			assertThat(this.redis.hasKey(key)).isTrue();
			clearInvocations(this.vets);
			VetPublicProfile cached = this.service.findById(id).orElseThrow();
			assertThat(cached).isEqualTo(stale);
			assertThat(cached.lastName()).isNotEqualTo(committedName);
			verifyNoInteractions(this.vets);
			assertThat(this.jdbc.queryForObject("SELECT last_name FROM vets WHERE id = ?", String.class, id))
				.isEqualTo(newLastName);
			System.out.println("DAY9_STALE_REFILL database=MySQL committed=New cached=Old invalidationCalled=true");
		}
		finally {
			// Never delete the fixture while a worker could still write its cache key.
			allowFill.countDown();
			executor.shutdown();
			boolean stopped = executor.awaitTermination(35, TimeUnit.SECONDS);
			if (!stopped) {
				if (reader != null) {
					reader.cancel(true);
				}
				executor.shutdownNow();
				stopped = executor.awaitTermination(5, TimeUnit.SECONDS);
			}
			assertThat(stopped).as("reader must stop before cleanup; retained vetId=%s, key=%s", vetId, ownedKey)
				.isTrue();
			try {
				if (ownedKey != null) {
					this.redis.delete(ownedKey);
					assertThat(this.redis.hasKey(ownedKey)).isFalse();
				}
			}
			finally {
				if (vetId != null) {
					final int id = vetId;
					transaction.executeWithoutResult(status -> this.jdbc.update("DELETE FROM vets WHERE id = ?", id));
					assertThat(this.jdbc.queryForObject("SELECT COUNT(*) FROM vets WHERE id = ?", Integer.class, id))
						.isZero();
				}
			}
			System.out.println("DAY9_STALE_REFILL_CLEANUP checked=true");
		}
	}

	private int insert(String sql, String... values) {
		GeneratedKeyHolder holder = new GeneratedKeyHolder();
		this.jdbc.update(connection -> {
			PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
			for (int i = 0; i < values.length; i++) {
				statement.setString(i + 1, values[i]);
			}
			return statement;
		}, holder);
		return holder.getKey().intValue();
	}

}
