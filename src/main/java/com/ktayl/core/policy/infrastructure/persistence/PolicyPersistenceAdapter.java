package com.ktayl.core.policy.infrastructure.persistence;

import com.ktayl.core.policy.domain.Policy;
import com.ktayl.core.policy.domain.PolicyRepository;
import com.ktayl.core.policy.domain.PolicyStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The persistence adapter (hexagonal, ADR-013): implements the domain {@link PolicyRepository} outbound
 * port, mapping between the aggregate and the JPA entity. The domain never sees JPA.
 */
@Component
class PolicyPersistenceAdapter implements PolicyRepository {

    private static final Logger log = LoggerFactory.getLogger(PolicyPersistenceAdapter.class);

    private final PolicyJpaRepository jpa;
    private final JdbcTemplate jdbc;

    PolicyPersistenceAdapter(PolicyJpaRepository jpa, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.jpa = jpa;
    }

    @Override
    public Optional<Policy> findForUpdate(UUID id) {
        return jpa.findForUpdate(id).map(PolicyPersistenceAdapter::toDomain);
    }

    @Override
    public Optional<Policy> findByContractNumber(String number) {
        return jpa.findByContractNumber(number).map(PolicyPersistenceAdapter::toDomain);
    }

    @Override
    public int nextSerial(String prefix) {
        var rows = jdbc.queryForList("""
                INSERT INTO policy.contract_counter AS c (prefix, last_serial) VALUES (?, 1)
                ON CONFLICT (prefix) DO UPDATE SET last_serial = c.last_serial + 1
                WHERE c.last_serial < 9999999
                RETURNING last_serial
                """, Integer.class, prefix);
        if (rows.isEmpty()) {
            throw new IllegalStateException("Contract number range exhausted for " + prefix);
        }
        int serial = rows.getFirst();
        if (serial >= 9_000_000 && (serial % 100_000 == 0 || serial >= 9_999_990)) {
            log.warn("Contract number range {} has {} serials remaining", prefix, 9_999_999 - serial);
        }
        return serial;
    }

    @Override
    public Policy save(Policy policy) {
        if (policy.contractNumber() != null && policy.contractNumber().startsWith("OT-")
                && policy.status() == PolicyStatus.ACTIVE) {
            log.warn("Review contract line mapping for policy {}", policy.id());
        }
        jpa.save(toEntity(policy));
        return policy;
    }

    @Override
    public Optional<Policy> findById(UUID id) {
        return jpa.findById(id).map(PolicyPersistenceAdapter::toDomain);
    }

    @Override
    public Optional<Policy> findByPolicyNumber(String policyNumber) {
        return jpa.findByPolicyNumber(policyNumber).map(PolicyPersistenceAdapter::toDomain);
    }

    @Override
    public List<Policy> list(PolicyStatus status, Instant afterCreatedAt, UUID afterId, int limit) {
        String s = status == null ? null : status.name();
        PageRequest page = PageRequest.of(0, limit);
        List<PolicyJpaEntity> rows = (afterCreatedAt == null)
                ? jpa.listFirstPage(s, page)
                : jpa.listAfter(s, afterCreatedAt, afterId, page);
        return rows.stream().map(PolicyPersistenceAdapter::toDomain).toList();
    }

    static PolicyJpaEntity toEntity(Policy p) {
        return new PolicyJpaEntity(p.id(), p.policyNumber(), p.contractNumber(), p.holderName(), p.productCode(), p.status().name(),
                p.effectiveDate(), p.expiryDate(), p.createdAt(), p.updatedAt());
    }

    static Policy toDomain(PolicyJpaEntity e) {
        return Policy.rehydrate(e.getId(), e.getPolicyNumber(), e.getContractNumber(), e.getHolderName(), e.getProductCode(),
                e.getEffectiveDate(), e.getExpiryDate(), PolicyStatus.valueOf(e.getStatus()),
                e.getCreatedAt(), e.getUpdatedAt());
    }
}
