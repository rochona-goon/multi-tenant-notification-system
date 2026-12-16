package io.github.rochona.notificationsystem.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.rochona.notificationsystem.config.RateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RateLimiterServiceTest {

    private RateLimitBucketProvider bucketProvider;
    private RateLimiterService rateLimiterService;
    private RateLimitProperties.Policy policy;


    @BeforeEach
    void setUp() {
        bucketProvider = mock(RateLimitBucketProvider.class);
        rateLimiterService = new RateLimiterService(bucketProvider);

        policy = new RateLimitProperties.Policy();
        policy.setCapacity(5);
        policy.setRefillTokens(5);
        policy.setRefillDuration(Duration.ofMinutes(1));
    }

    private Bucket createBucket() {
        Bandwidth limit = Bandwidth.builder()
                .capacity(5)
                .refillGreedy(5, Duration.ofMinutes(1))
                .build();

        return Bucket.builder()
                .addLimit(limit)
                .build();
    }

    @Test
    void shouldAllowRequestWhenTokensAreAvailable() {
        Bucket bucket = createBucket();

        when(bucketProvider.resolveBucket("TENANT:1", policy))
                .thenReturn(bucket);

        assertThat(rateLimiterService.isAllowed("TENANT:1", policy)).isTrue();

        verify(bucketProvider).resolveBucket("TENANT:1", policy);
    }

    @Test
    void shouldRejectRequestWhenNoTokensAreAvailable() {
        Bucket bucket = createBucket();

        when(bucketProvider.resolveBucket("TENANT:1", policy))
                .thenReturn(bucket);

        // Consume all five available tokens.
        for (int i = 0; i < 5; i++) {
            bucket.tryConsume(1);
        }

        assertThat(rateLimiterService.isAllowed("TENANT:1", policy)).isFalse();
    }

    @Test
    void shouldResolveBucketForEachTenant() {
        Bucket tenantOneBucket = createBucket();
        Bucket tenantTwoBucket = createBucket();

        when(bucketProvider.resolveBucket("TENANT:1", policy))
                .thenReturn(tenantOneBucket);

        when(bucketProvider.resolveBucket("TENANT:2", policy))
                .thenReturn(tenantTwoBucket);

        assertThat(rateLimiterService.isAllowed("TENANT:1", policy))
                .isTrue();

        assertThat(rateLimiterService.isAllowed("TENANT:2", policy))
                .isTrue();

        verify(bucketProvider).resolveBucket("TENANT:1", policy);
        verify(bucketProvider).resolveBucket("TENANT:2", policy);
    }

    @Test
    void shouldRejectExhaustedTenantWithoutAffectingOtherTenants() {
        Bucket tenantOneBucket = createBucket();
        Bucket tenantTwoBucket = createBucket();

        when(bucketProvider.resolveBucket("TENANT:1", policy))
                .thenReturn(tenantOneBucket);

        when(bucketProvider.resolveBucket("TENANT:2", policy))
                .thenReturn(tenantTwoBucket);

        // Exhaust tenant 1's bucket.
        for (int i = 0; i < 5; i++) {
            tenantOneBucket.tryConsume(1);
        }

        assertThat(rateLimiterService.isAllowed("TENANT:1", policy)).isFalse();

        assertThat(rateLimiterService.isAllowed("TENANT:2", policy)).isTrue();

        verify(bucketProvider).resolveBucket("TENANT:1", policy);
        verify(bucketProvider).resolveBucket("TENANT:2", policy);
    }


    @Test
    void shouldAllowRegistrationRequestUsingIpBasedBucket() {
        Bucket registrationBucket = createBucket();

        RateLimitProperties.Policy registrationPolicy = new RateLimitProperties.Policy();

        registrationPolicy.setCapacity(5);
        registrationPolicy.setRefillTokens(5);
        registrationPolicy.setRefillDuration(Duration.ofMinutes(1));

        String bucketKey = "IP:192.168.1.10";

        when(bucketProvider.resolveBucket(bucketKey, registrationPolicy))
                .thenReturn(registrationBucket);

        assertThat(rateLimiterService.isAllowed(bucketKey, registrationPolicy)).isTrue();

        verify(bucketProvider).resolveBucket(bucketKey, registrationPolicy);
    }

}