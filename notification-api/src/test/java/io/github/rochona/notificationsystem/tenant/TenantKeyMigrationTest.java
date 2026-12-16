package io.github.rochona.notificationsystem.tenant;

import io.github.rochona.notificationsystem.tenant.security.ApiKeyGenerator;
import io.github.rochona.notificationsystem.tenant.security.ApiKeyHasher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class TenantKeyMigrationTest {

    @Test
    void generateReplacementKeyForExistingTenant(){
        ApiKeyGenerator apiKeyGenerator = new ApiKeyGenerator();
        ApiKeyHasher apiKeyHasher = new ApiKeyHasher();

        String rawApiKey = apiKeyGenerator.generateApiKey();
        String apiKeyHash = apiKeyHasher.hashApiKey(rawApiKey);

        assertNotNull(rawApiKey);
        assertNotNull(apiKeyHash);
        assertNotEquals(rawApiKey, apiKeyHash);
    }
}
