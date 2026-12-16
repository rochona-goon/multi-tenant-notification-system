package io.github.rochona.notificationsystem.ratelimit;

import io.github.rochona.notificationsystem.config.RateLimitProperties;
import io.github.bucket4j.Bucket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryBucketProviderTest {

    private InMemoryBucketProvider bucketProvider;
    private RateLimitProperties.Policy policy;
    private RateLimitProperties rateLimitProperties;


    @BeforeEach
    void setUp() {
        bucketProvider = new InMemoryBucketProvider(rateLimitProperties);

        policy = new RateLimitProperties.Policy();
        policy.setCapacity(5);
        policy.setRefillTokens(5);
        policy.setRefillDuration(Duration.ofMinutes(1));
    }

    @Test
    void shouldCreateBucketForNewTenant() {
        Bucket bucket = bucketProvider.resolveBucket("TENANT:1", policy);

        assertThat(bucket).isNotNull();
        assertThat(bucket.tryConsume(5)).isTrue();
        assertThat(bucket.tryConsume(1)).isFalse();
    }

    @Test
    void shouldReturnSameBucketForSameKey() {
        Bucket firstBucket = bucketProvider.resolveBucket("TENANT:1", policy);

        Bucket secondBucket = bucketProvider.resolveBucket("TENANT:1", policy);

        assertThat(firstBucket).isSameAs(secondBucket);
    }

    @Test
    void shouldMaintainIndependentBucketsForDifferentKeys() {
        Bucket tenantOneBucket = bucketProvider.resolveBucket("TENANT:1", policy);

        Bucket tenantTwoBucket = bucketProvider.resolveBucket("TENANT:2", policy);

        tenantOneBucket.tryConsume(5);

        assertThat(tenantOneBucket.tryConsume(1)).isFalse();
        assertThat(tenantTwoBucket.tryConsume(1)).isTrue();
    }

    @Test
    void shouldMaintainIndependentBucketsForTenantAndIpKeys() {
        Bucket tenantBucket = bucketProvider.resolveBucket("TENANT:1", policy);

        Bucket ipBucket = bucketProvider.resolveBucket("IP:192.168.1.10", policy);

        tenantBucket.tryConsume(5);

        assertThat(tenantBucket.tryConsume(1)).isFalse();
        assertThat(ipBucket.tryConsume(1)).isTrue();
    }


}