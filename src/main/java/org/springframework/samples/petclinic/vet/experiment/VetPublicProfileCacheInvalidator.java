package org.springframework.samples.petclinic.vet.experiment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.data.redis.core.StringRedisTemplate;

@Component
@Profile("redis-experiment")
public class VetPublicProfileCacheInvalidator {

	private static final Logger log = LoggerFactory.getLogger(VetPublicProfileCacheInvalidator.class);

	private static final String KEY_PREFIX = "petclinic:day8:vet:public:v1:";

	private final StringRedisTemplate redis;

	public VetPublicProfileCacheInvalidator(StringRedisTemplate redis) {
		this.redis = redis;
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
	public void onChanged(VetProfileChanged event) {
		try {
			redis.delete(KEY_PREFIX + event.vetId());
		}
		catch (DataAccessException ex) {
			log.warn("Vet profile cache invalidation failed after commit for vet {}", event.vetId(), ex);
		}
	}

}
