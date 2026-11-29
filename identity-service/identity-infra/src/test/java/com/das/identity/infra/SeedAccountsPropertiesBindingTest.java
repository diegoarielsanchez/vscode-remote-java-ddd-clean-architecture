package com.das.identity.infra;

import com.das.identity.infra.SeedAccountsProperties.Account;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The per-rep accounts bind from the names the README and docker-compose.yml document. */
@DisplayName("SeedAccountsProperties binding")
class SeedAccountsPropertiesBindingTest {

    private static final String HASH = "$2a$12$oxidnedWihAzJbsAXyZH5OX3caBTkilYZ5Zn0pqpUt.Fv/CiYUH26";

    private static SeedAccountsProperties bind(org.springframework.core.env.PropertySource<?> source) {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(source);
        return new Binder(ConfigurationPropertySources.from(sources))
                .bindOrCreate("identity", SeedAccountsProperties.class);
    }

    @Test
    @DisplayName("should bind MSR accounts from IDENTITY_MSRUSERS_<n>_* environment variables")
    void shouldBindFromEnvironmentVariables() {
        SeedAccountsProperties props = bind(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(
                "IDENTITY_MSRUSERS_0_USERNAME", "ana",
                "IDENTITY_MSRUSERS_0_PASSWORDHASH", HASH,
                "IDENTITY_MSRUSERS_0_MEDICALSALESREPID", "msr-1",
                "IDENTITY_MSRUSERS_1_USERNAME", "bruno",
                "IDENTITY_MSRUSERS_1_PASSWORDHASH", HASH,
                "IDENTITY_MSRUSERS_1_MEDICALSALESREPID", "msr-2")));

        assertEquals(List.of(new Account("ana", HASH, "msr-1"), new Account("bruno", HASH, "msr-2")),
                props.msrUsers());
    }

    @Test
    @DisplayName("should bind MSR accounts from identity.msr-users[n].* properties")
    void shouldBindFromProperties() {
        SeedAccountsProperties props = bind(new MapPropertySource("props", Map.of(
                "identity.msr-users[0].username", "ana",
                "identity.msr-users[0].password-hash", HASH,
                "identity.msr-users[0].medical-sales-rep-id", "msr-1")));

        assertEquals(List.of(new Account("ana", HASH, "msr-1")), props.msrUsers());
    }

    @Test
    @DisplayName("should default to no MSR accounts")
    void shouldDefaultToNoMsrAccounts() {
        SeedAccountsProperties props = bind(new MapPropertySource("props", Map.of(
                "identity.seed-user.username", "user")));

        assertTrue(props.msrUsers().isEmpty());
    }
}
