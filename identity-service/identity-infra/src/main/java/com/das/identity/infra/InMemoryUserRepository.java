package com.das.identity.infra;

import com.das.identity.domain.entities.User;
import com.das.identity.domain.entities.UserId;
import com.das.identity.domain.entities.UserRole;
import com.das.identity.domain.ports.UserRepository;
import com.das.identity.infra.SeedAccountsProperties.Account;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * In-memory UserRepository.
 * <p>
 * Replace this with a JPA/DB-backed implementation without changing the domain.
 * Seeds the accounts in {@link SeedAccountsProperties}: the regular user, and optionally the
 * AI Agent Service and an administrator. Passwords arrive already BCrypt-hashed, so no
 * plain-text credential lives in source or config (OWASP A07). The dev profile supplies a
 * default regular user; the prod profile requires it from the environment. The agent, the
 * admin and the per-rep accounts exist only when configured, in every profile.
 * <p>
 * Misconfiguration fails startup instead of silently changing who can do what: duplicate
 * usernames, one MSR linked to two accounts, an MSR account without its MSR, and an agent or
 * admin linked to an MSR are all refused.
 */
@Service
@EnableConfigurationProperties(SeedAccountsProperties.class)
public class InMemoryUserRepository implements UserRepository {

    private static final Logger log = LoggerFactory.getLogger(InMemoryUserRepository.class);

    /** Same shape Spring's BCryptPasswordEncoder accepts; anything else could never match. */
    private static final Pattern BCRYPT_HASH = Pattern.compile("\\$2[aby]?\\$\\d\\d\\$[./0-9A-Za-z]{53}");

    private final Map<String, User> store = new ConcurrentHashMap<>();

    public InMemoryUserRepository(SeedAccountsProperties accounts) {
        Set<String> linkedReps = new HashSet<>();
        seed("identity.seed-user", accounts.seedUser(), List.of(UserRole.ROLE_USER),
                "no user can log in", linkedReps);
        // ROLE_USER too: the agent and admin read records before acting on them.
        seed("identity.agent-user", privileged("identity.agent-user", accounts.agentUser()),
                List.of(UserRole.ROLE_USER, UserRole.ROLE_AGENT),
                "no one can approve orders or change stock", linkedReps);
        seed("identity.admin-user", privileged("identity.admin-user", accounts.adminUser()),
                List.of(UserRole.ROLE_USER, UserRole.ROLE_ADMIN),
                "no one can manage the catalog or activate records", linkedReps);

        List<Account> reps = accounts.msrUsers();
        for (int i = 0; i < reps.size(); i++) {
            String property = "identity.msr-users[" + i + "]";
            Account rep = reps.get(i);
            if (rep.isConfigured() && !rep.hasMedicalSalesRep()) {
                // Without msr_id the account is just another plain user — almost certainly a typo.
                throw new IllegalStateException(property + ".medical-sales-rep-id is required");
            }
            seed(property, rep, List.of(UserRole.ROLE_USER), null, linkedReps);
        }
        log.info("Seeded {} account(s), {} linked to a Medical Sales Rep", store.size(), linkedReps.size());
    }

    /**
     * The agent and admin never act as an MSR: an msr_id would let them manage that rep's own
     * visits and orders on top of their privileged role, merging the two rules A01 keeps apart.
     */
    private static Account privileged(String property, Account account) {
        if (account != null && account.hasMedicalSalesRep()) {
            throw new IllegalStateException(property + " must not be linked to a Medical Sales Rep;"
                    + " give the rep an identity.msr-users account instead");
        }
        return account;
    }

    private void seed(String property, Account account, List<UserRole> roles, String consequenceIfMissing,
                      Set<String> linkedReps) {
        if (account == null || !account.isConfigured()) {
            if (consequenceIfMissing != null) {
                log.info("No {}.username configured — {}", property, consequenceIfMissing);
            }
            return;
        }
        if (account.passwordHash() == null || !BCRYPT_HASH.matcher(account.passwordHash()).matches()) {
            // Fail fast: a plain-text password here would otherwise just never authenticate.
            throw new IllegalStateException(
                    property + ".password-hash must be a BCrypt hash, not a plain-text password");
        }
        if (store.containsKey(account.username())) {
            // Otherwise the later account silently replaces the earlier one, roles and all.
            throw new IllegalStateException(property + ".username '" + account.username()
                    + "' is already used by another account");
        }
        if (account.hasMedicalSalesRep() && !linkedReps.add(account.medicalSalesRepId())) {
            throw new IllegalStateException(property + ".medical-sales-rep-id is already linked to another account");
        }
        store.put(account.username(), User.reconstitute(UserId.random(), account.username(),
                account.passwordHash(), roles, true, account.hasMedicalSalesRep() ? account.medicalSalesRepId() : null));
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return Optional.ofNullable(store.get(username));
    }

    @Override
    public void save(User user) {
        store.put(user.getUsername(), user);
    }
}
