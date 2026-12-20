package com.ktayl.core.policy.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ktayl.core.policy.application.CreatePolicyCommand;
import com.ktayl.core.policy.application.PolicyService;
import com.ktayl.core.policy.application.UpdatePolicyCommand;
import com.ktayl.core.policy.domain.IllegalPolicyTransitionException;
import com.ktayl.core.policy.domain.Policy;
import com.ktayl.core.policy.domain.PolicyAlreadyExistsException;
import com.ktayl.core.policy.domain.PolicyStatus;
import com.ktayl.core.screening.api.ScreeningGate;
import com.ktayl.core.screening.api.ScreeningOutcome;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * L2 — the underwriting bind path through the WHOLE module stack against a REAL Postgres + the REAL Flyway
 * migrations (V10 creates the {@code policy} schema). Proves what L1 (pure domain) and mocks cannot: the
 * entity↔domain mapping round-trips against the real columns ({@code ddl-auto=validate}), the DORA-Art.9
 * audit rows (BF-POL-03) are actually written with the right {@code from→to}/actor/reason, the policy_number
 * UNIQUE constraint backstops the 409 idempotency contract, and resolve-by-number returns the live row.
 * Wires {@link PolicyService} over the two real adapters (not mocks). Runs in CI.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import({PolicyService.class, PolicyPersistenceAdapter.class, PolicyAuditAdapter.class,
        PolicyBindFlowIntegrationTest.StubScreeningGate.class})
class PolicyBindFlowIntegrationTest {

    /**
     * The bind now screens through {@link ScreeningGate} (RC-02 S2); this slice test isn't about the gate,
     * so stub an ALLOW so the bind flow proceeds (the HOLD path is covered by {@code PolicyServiceTest}).
     */
    @TestConfiguration
    static class StubScreeningGate {
        @Bean
        ScreeningGate screeningGate() {
            return (party, gate, actor) -> new ScreeningOutcome("ALLOW", null, "test");
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired PolicyService policies;
    @Autowired PolicyAuditJpaRepository auditLog;

    private CreatePolicyCommand cmd(String number) {
        return new CreatePolicyCommand(number, "ACME SA", "MARINE",
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1));
    }

    @Test
    void the_bind_flow_persists_active_and_writes_the_dora_audit_trail() {
        Policy created = policies.create(cmd("POL-BIND-1"), "svc.underwriting");
        assertThat(created.status()).isEqualTo(PolicyStatus.DRAFT);

        policies.submit(created.id(), "svc.underwriting");
        policies.activate(created.id(), "svc.underwriting");

        // re-read from the DB (not the returned aggregate) to prove it was persisted
        assertThat(policies.get(created.id()).status()).isEqualTo(PolicyStatus.ACTIVE);

        // BF-POL-03: one immutable audit row per transition, in order, with actor + from→to
        List<PolicyAuditEntity> trail = auditLog.findAll().stream()
                .filter(a -> a.getPolicyId().equals(created.id()))
                .sorted((a, b) -> a.getAt().compareTo(b.getAt()))
                .toList();
        assertThat(trail).extracting(PolicyAuditEntity::getAction).containsExactly("CREATE", "SUBMIT", "ACTIVATE");
        assertThat(trail).allSatisfy(a -> assertThat(a.getActorId()).isEqualTo("svc.underwriting"));
        assertThat(trail.get(2).getFromStatus()).isEqualTo("SUBMITTED");
        assertThat(trail.get(2).getToStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void a_duplicate_policy_number_is_rejected_and_resolvable() {
        policies.create(cmd("POL-DUP-1"), "svc.underwriting");

        assertThatThrownBy(() -> policies.create(cmd("POL-DUP-1"), "svc.underwriting"))
                .isInstanceOf(PolicyAlreadyExistsException.class);

        // the PAS idempotency contract: the caller resolves the existing one by number
        assertThat(policies.findByPolicyNumber("POL-DUP-1")).isPresent();
        assertThat(policies.findByPolicyNumber("POL-UNKNOWN")).isEmpty();
    }

    @Test
    void keyset_pagination_pages_through_in_created_order_with_a_cursor() {
        // create 5 DRAFT policies; page them 2 at a time via the (createdAt,id) keyset
        for (int i = 0; i < 5; i++) {
            policies.create(cmd("POL-PAGE-" + i), "svc.underwriting");
        }
        java.util.List<com.ktayl.core.policy.domain.Policy> page1 =
                policies.list(com.ktayl.core.policy.domain.PolicyStatus.DRAFT, null, null, 2);
        assertThat(page1).hasSize(2);
        var last = page1.get(1);
        java.util.List<com.ktayl.core.policy.domain.Policy> page2 =
                policies.list(com.ktayl.core.policy.domain.PolicyStatus.DRAFT, last.createdAt(), last.id(), 2);
        assertThat(page2).hasSize(2);
        // no overlap between the pages (the keyset excludes the cursor row)
        assertThat(page2).noneSatisfy(p -> assertThat(p.id()).isEqualTo(last.id()));
        // the status filter excludes a non-DRAFT policy
        var active = policies.create(cmd("POL-PAGE-ACTIVE"), "svc.underwriting");
        policies.submit(active.id(), "svc.underwriting");
        policies.activate(active.id(), "svc.underwriting");
        assertThat(policies.list(com.ktayl.core.policy.domain.PolicyStatus.ACTIVE, null, null, 50))
                .anySatisfy(p -> assertThat(p.policyNumber()).isEqualTo("POL-PAGE-ACTIVE"))
                .allSatisfy(p -> assertThat(p.status()).isEqualTo(com.ktayl.core.policy.domain.PolicyStatus.ACTIVE));
    }

    @Test
    void update_persists_new_details_on_a_draft_and_audits_it() {
        var p = policies.create(cmd("POL-UPD-1"), "svc.underwriting");
        policies.update(p.id(), new UpdatePolicyCommand(
                "ACME RENAMED", "AVIATION", java.time.LocalDate.of(2026, 3, 1), java.time.LocalDate.of(2027, 3, 1)),
                "agent.kanmegnea");
        var reread = policies.get(p.id());
        assertThat(reread.holderName()).isEqualTo("ACME RENAMED");
        assertThat(reread.productCode()).isEqualTo("AVIATION");
        assertThat(auditLog.findAll()).anySatisfy(a -> {
            assertThat(a.getPolicyId()).isEqualTo(p.id());
            assertThat(a.getAction()).isEqualTo("UPDATE");
        });
    }

    @Test
    void cancel_persists_the_terminal_state_with_a_reason_in_the_audit() {
        Policy p = policies.create(cmd("POL-CXL-1"), "svc.underwriting");
        policies.submit(p.id(), "svc.underwriting");
        policies.activate(p.id(), "svc.underwriting");

        policies.cancel(p.id(), "NON_PAYMENT", "agent.kanmegnea");

        assertThat(policies.get(p.id()).status()).isEqualTo(PolicyStatus.CANCELLED);
        PolicyAuditEntity cancel = auditLog.findAll().stream()
                .filter(a -> a.getPolicyId().equals(p.id()) && a.getAction().equals("CANCEL"))
                .findFirst().orElseThrow();
        assertThat(cancel.getReason()).isEqualTo("NON_PAYMENT");
        assertThat(cancel.getActorId()).isEqualTo("agent.kanmegnea");
        assertThat(cancel.getFromStatus()).isEqualTo("ACTIVE");
    }

    @Autowired JdbcTemplate jdbc;

    @Test
    void assignsAtActivationUsingEditedDraftAndPreservesBothReferences() {
        var id = policies.create(cmd("UW-ABCDEF012345"), "agent").id();
        policies.update(id, new UpdatePolicyCommand(
                "ACME", "COMM_PROP", LocalDate.of(2027, 1, 1), LocalDate.of(2028, 1, 1)), "agent");
        assertThat(policies.submit(id, "agent").contractNumber()).isNull();
        assertThat(policies.activate(id, "agent").contractNumber()).isEqualTo("CP-27-0000001");
        policies.cancel(id, "NON_PAYMENT", "agent");
        assertThat(policies.findByContractNumber("cp270000001").orElseThrow().id()).isEqualTo(id);
        assertThat(policies.findByPolicyNumber("UW-ABCDEF012345").orElseThrow().contractNumber())
                .isEqualTo("CP-27-0000001");
    }

    @Test
    void exhaustedRangeStopsIssuance() {
        var id = policies.create(cmd("UW-FULL"), "agent").id();
        policies.submit(id, "agent");
        jdbc.update("INSERT INTO policy.contract_counter VALUES ('MA-26', 9999999)");
        assertThatThrownBy(() -> policies.activate(id, "agent"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("exhausted");
        assertThat(policies.get(id).contractNumber()).isNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentActivationsAllocateOncePerPolicy() throws Exception {
        var ids = List.of("UW-A", "UW-B").stream().map(number -> {
            var id = policies.create(cmd(number), "agent").id();
            policies.update(id, new UpdatePolicyCommand(
                    "ACME", "ENGINEERING", LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1)), "agent");
            return policies.submit(id, "agent").id();
        }).toList();
        try (var pool = Executors.newFixedThreadPool(3)) {
            var start = new CyclicBarrier(3);
            var results = Stream.of(ids.getFirst(), ids.getFirst(), ids.getLast())
                    .map(id -> pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        try {
                            return policies.activate(id, "agent").contractNumber();
                        } catch (IllegalPolicyTransitionException conflict) {
                            return "conflict";
                        }
                    })).toList();
            var numbers = new ArrayList<String>();
            for (var result : results) {
                numbers.add(result.get(20, TimeUnit.SECONDS));
            }
            assertThat(numbers).containsExactlyInAnyOrder("EN-26-0000001", "EN-26-0000002", "conflict");
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void rollbackReleasesSerialAndRestoresSubmittedPolicy(@Autowired PlatformTransactionManager manager) {
        var id = policies.create(cmd("UW-ROLLBACK"), "agent").id();
        policies.submit(id, "agent");
        new TransactionTemplate(manager).executeWithoutResult(tx -> {
            assertThat(policies.activate(id, "agent").contractNumber()).isEqualTo("MA-26-0000001");
            tx.setRollbackOnly();
        });
        assertThat(policies.get(id).status()).isEqualTo(PolicyStatus.SUBMITTED);
        assertThat(policies.get(id).contractNumber()).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM policy.contract_counter WHERE prefix='MA-26'",
                Integer.class)).isZero();
    }
}
