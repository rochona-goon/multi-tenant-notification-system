package io.github.rochona.notificationsystem.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.rochona.notificationsystem.config.RateLimitProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class InMemoryBucketProvider implements RateLimitBucketProvider {

    private final RateLimitProperties rateLimitProperties;

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    public Bucket resolveBucket(String bucketKey, RateLimitProperties.Policy policy) {
        return buckets.computeIfAbsent(
                bucketKey,
                key -> createBucket(policy)
        );
    }

    private Bucket createBucket(RateLimitProperties.Policy policy) {
        Bandwidth limit = Bandwidth.builder()
                .capacity(policy.getCapacity())
                .refillGreedy(
                        policy.getRefillTokens(),
                        policy.getRefillDuration()
                )
                .build();

        return Bucket.builder()
                .addLimit(limit)
                .build();
    }
}