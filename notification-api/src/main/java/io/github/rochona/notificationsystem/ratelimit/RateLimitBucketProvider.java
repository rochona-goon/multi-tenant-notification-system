package io.github.rochona.notificationsystem.ratelimit;

import io.github.bucket4j.Bucket;
import io.github.rochona.notificationsystem.config.RateLimitProperties;
import org.springframework.stereotype.Component;

@Component
public interface RateLimitBucketProvider {
    Bucket resolveBucket(String bucketKey, RateLimitProperties.Policy policy);
}
