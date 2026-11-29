package com.das.identity.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Accounts {@link InMemoryUserRepository} seeds at startup, bound from {@code identity.*}.
 * Any account left without a username is simply not created.
 *
 * @param seedUser  regular user (ROLE_USER)
 * @param agentUser the AI Agent Service (ROLE_USER + ROLE_AGENT): approves orders, changes stock
 * @param adminUser administrator (ROLE_USER + ROLE_ADMIN): manages the catalog, activates records
 * @param msrUsers  one account per Medical Sales Rep (ROLE_USER, each with its own {@code msr_id}),
 *                  bound from {@code identity.msr-users[n].*} — as environment variables
 *                  {@code IDENTITY_MSRUSERS_<n>_USERNAME}, {@code _PASSWORDHASH} and {@code _MEDICALSALESREPID}
 */
@ConfigurationProperties(prefix = "identity")
public record SeedAccountsProperties(Account seedUser, Account agentUser, Account adminUser, List<Account> msrUsers) {

    public SeedAccountsProperties {
        msrUsers = msrUsers == null ? List.of() : List.copyOf(msrUsers);
    }

    /**
     * @param passwordHash      BCrypt hash — never a plain-text password
     * @param medicalSalesRepId optional MSR this account acts as (emitted as the {@code msr_id} claim)
     */
    public record Account(String username, String passwordHash, String medicalSalesRepId) {

        boolean isConfigured() {
            return username != null && !username.isBlank();
        }

        boolean hasMedicalSalesRep() {
            return medicalSalesRepId != null && !medicalSalesRepId.isBlank();
        }
    }
}
