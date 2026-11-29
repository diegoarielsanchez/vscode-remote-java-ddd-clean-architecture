package com.das.identity.infra;

import com.das.identity.domain.entities.User;
import com.das.identity.domain.entities.UserId;
import com.das.identity.domain.entities.UserRole;
import com.das.identity.infra.SeedAccountsProperties.Account;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("InMemoryUserRepository")
class InMemoryUserRepositoryTest {

    /** BCrypt (cost 12) of the dev password — the same default application.properties ships. */
    private static final String SEED_HASH = "$2a$12$oxidnedWihAzJbsAXyZH5OX3caBTkilYZ5Zn0pqpUt.Fv/CiYUH26";

    private InMemoryUserRepository repository;

    private static InMemoryUserRepository repo(Account seed, Account agent, Account admin) {
        return new InMemoryUserRepository(new SeedAccountsProperties(seed, agent, admin, List.of()));
    }

    private static InMemoryUserRepository repo(Account seed, List<Account> reps) {
        return new InMemoryUserRepository(new SeedAccountsProperties(seed, null, null, reps));
    }

    private static Account account(String username, String passwordHash) {
        return new Account(username, passwordHash, null);
    }

    @BeforeEach
    void setUp() {
        repository = repo(account("user", SEED_HASH), null, null);
    }

    // ── seeding ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("should seed the configured user on construction")
    void shouldSeedConfiguredUser() {
        Optional<User> user = repository.findByUsername("user");

        assertTrue(user.isPresent());
        assertEquals("user", user.get().getUsername());
    }

    @Test
    @DisplayName("the seeded user should be active and hold ROLE_USER")
    void seededUserShouldBeActiveWithUserRole() {
        User user = repository.findByUsername("user").orElseThrow();

        assertTrue(user.isActive());
        assertEquals(List.of(UserRole.ROLE_USER), user.getRoles());
    }

    @Test
    @DisplayName("should store the configured hash as-is, so it verifies with real BCrypt")
    void shouldStoreConfiguredHash() {
        User user = repository.findByUsername("user").orElseThrow();

        assertEquals(SEED_HASH, user.getPasswordHash());
        assertTrue(new BCryptPasswordEncoderAdapter().matches("Apatehia65$", user.getPasswordHash()));
    }

    @Test
    @DisplayName("should seed nobody when no username is configured")
    void shouldSeedNobodyWithoutUsername() {
        InMemoryUserRepository empty = repo(null, null, null);

        assertTrue(empty.findByUsername("user").isEmpty());
    }

    @Test
    @DisplayName("should refuse to start with a plain-text password instead of a BCrypt hash")
    void shouldRejectPlainTextPassword() {
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", "Apatehia65$"), null, null));
    }

    @Test
    @DisplayName("should seed the agent account with ROLE_AGENT when configured")
    void shouldSeedAgentWithAgentRole() {
        InMemoryUserRepository repo = repo(account("user", SEED_HASH), account("agent", SEED_HASH), null);

        assertEquals(List.of(UserRole.ROLE_USER, UserRole.ROLE_AGENT),
                repo.findByUsername("agent").orElseThrow().getRoles());
        assertEquals(List.of(UserRole.ROLE_USER), repo.findByUsername("user").orElseThrow().getRoles(),
                "the regular user must never receive ROLE_AGENT");
    }

    @Test
    @DisplayName("should seed no agent by default, so nobody can approve orders or change stock")
    void shouldSeedNoAgentByDefault() {
        assertTrue(repository.findByUsername("agent").isEmpty());
    }

    @Test
    @DisplayName("should refuse to start with a plain-text agent password")
    void shouldRejectPlainTextAgentPassword() {
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", SEED_HASH), account("agent", "secret"), null));
    }

    @Test
    @DisplayName("should seed the admin account with ROLE_ADMIN when configured")
    void shouldSeedAdminWithAdminRole() {
        InMemoryUserRepository repo = repo(account("user", SEED_HASH), null, account("admin", SEED_HASH));

        assertEquals(List.of(UserRole.ROLE_USER, UserRole.ROLE_ADMIN),
                repo.findByUsername("admin").orElseThrow().getRoles());
        assertTrue(repo.findByUsername("agent").isEmpty(), "the agent is configured separately");
    }

    @Test
    @DisplayName("should link an account to its Medical Sales Rep when configured")
    void shouldCarryMedicalSalesRepId() {
        InMemoryUserRepository repo = repo(new Account("rep", SEED_HASH, "msr-42"), null, null);

        assertEquals(Optional.of("msr-42"), repo.findByUsername("rep").orElseThrow().getMedicalSalesRepId());
        assertTrue(repository.findByUsername("user").orElseThrow().getMedicalSalesRepId().isEmpty());
    }

    @Test
    @DisplayName("a blank Medical Sales Rep id should mean no link, not an empty msr_id claim")
    void blankMedicalSalesRepIdShouldMeanNoLink() {
        InMemoryUserRepository repo = repo(new Account("user", SEED_HASH, ""), null, null);

        assertTrue(repo.findByUsername("user").orElseThrow().getMedicalSalesRepId().isEmpty());
    }

    // ── per-rep accounts ─────────────────────────────────────────────────────

    @Test
    @DisplayName("should seed each MSR account with ROLE_USER only and its own Medical Sales Rep")
    void shouldSeedEachMsrAccount() {
        InMemoryUserRepository repo = repo(account("user", SEED_HASH), List.of(
                new Account("ana", SEED_HASH, "msr-1"),
                new Account("bruno", SEED_HASH, "msr-2")));

        User ana = repo.findByUsername("ana").orElseThrow();
        User bruno = repo.findByUsername("bruno").orElseThrow();
        assertEquals(List.of(UserRole.ROLE_USER), ana.getRoles());
        assertEquals(List.of(UserRole.ROLE_USER), bruno.getRoles());
        assertEquals(Optional.of("msr-1"), ana.getMedicalSalesRepId());
        assertEquals(Optional.of("msr-2"), bruno.getMedicalSalesRepId());
        assertTrue(repo.findByUsername("user").orElseThrow().getMedicalSalesRepId().isEmpty(),
                "the regular user stays unlinked");
    }

    @Test
    @DisplayName("should skip MSR entries left without a username")
    void shouldSkipUnconfiguredMsrEntries() {
        InMemoryUserRepository repo = repo(account("user", SEED_HASH), List.of(
                new Account("", "", ""), new Account("ana", SEED_HASH, "msr-1"), new Account(null, null, null)));

        assertTrue(repo.findByUsername("ana").isPresent());
        assertTrue(repo.findByUsername("").isEmpty());
    }

    @Test
    @DisplayName("should refuse an MSR account without its Medical Sales Rep")
    void shouldRejectMsrAccountWithoutRep() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> repo(null, List.of(new Account("ana", SEED_HASH, " "))));
        assertTrue(e.getMessage().contains("identity.msr-users[0].medical-sales-rep-id"), e.getMessage());
    }

    @Test
    @DisplayName("should refuse an MSR account with a plain-text password")
    void shouldRejectPlainTextMsrPassword() {
        assertThrows(IllegalStateException.class,
                () -> repo(null, List.of(new Account("ana", "secret", "msr-1"))));
    }

    @Test
    @DisplayName("should refuse a username used by two accounts instead of letting the later one win")
    void shouldRejectDuplicateUsername() {
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", SEED_HASH), List.of(new Account("user", SEED_HASH, "msr-1"))));
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", SEED_HASH), null, account("user", SEED_HASH)),
                "an admin named like the regular user would otherwise replace it");
    }

    @Test
    @DisplayName("should refuse one Medical Sales Rep linked to two accounts")
    void shouldRejectRepLinkedTwice() {
        assertThrows(IllegalStateException.class, () -> repo(new Account("user", SEED_HASH, "msr-1"),
                List.of(new Account("ana", SEED_HASH, "msr-1"))));
        assertThrows(IllegalStateException.class, () -> repo(null, List.of(
                new Account("ana", SEED_HASH, "msr-1"), new Account("bruno", SEED_HASH, "msr-1"))));
    }

    @Test
    @DisplayName("should refuse an agent or admin linked to a Medical Sales Rep")
    void shouldRejectPrivilegedAccountLinkedToRep() {
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", SEED_HASH), new Account("agent", SEED_HASH, "msr-1"), null));
        assertThrows(IllegalStateException.class,
                () -> repo(account("user", SEED_HASH), null, new Account("admin", SEED_HASH, "msr-1")));
    }

    // ── lookup ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("should return empty for an unknown username")
    void shouldReturnEmptyForUnknownUser() {
        assertTrue(repository.findByUsername("ghost").isEmpty());
    }

    @Test
    @DisplayName("lookup should be case-sensitive")
    void lookupShouldBeCaseSensitive() {
        assertTrue(repository.findByUsername("USER").isEmpty());
    }

    // ── save ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("should store and retrieve a saved user")
    void shouldRoundTripSavedUser() {
        User alice = User.create("alice", "hashed:secret", List.of(UserRole.ROLE_ADMIN));

        repository.save(alice);

        User found = repository.findByUsername("alice").orElseThrow();
        assertEquals(alice.getId(), found.getId());
        assertEquals(List.of(UserRole.ROLE_ADMIN), found.getRoles());
    }

    @Test
    @DisplayName("saving the same username twice should overwrite the previous record")
    void shouldOverwriteOnDuplicateUsername() {
        repository.save(User.reconstitute(new UserId("id-1"), "alice", "hashed:one",
                List.of(UserRole.ROLE_USER), true));
        repository.save(User.reconstitute(new UserId("id-2"), "alice", "hashed:two",
                List.of(UserRole.ROLE_ADMIN), true));

        User found = repository.findByUsername("alice").orElseThrow();
        assertEquals("id-2", found.getId().value());
        assertEquals(List.of(UserRole.ROLE_ADMIN), found.getRoles());
    }

    @Test
    @DisplayName("should keep the seeded user alongside newly saved users")
    void shouldNotEvictSeededUser() {
        repository.save(User.create("alice", "hashed:secret", List.of(UserRole.ROLE_USER)));

        assertTrue(repository.findByUsername("user").isPresent());
        assertTrue(repository.findByUsername("alice").isPresent());
    }
}
