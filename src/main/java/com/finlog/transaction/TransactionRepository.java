package com.finlog.transaction;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    List<Transaction> findByUserIdOrderByOccurredAtDesc(UUID userId, Pageable pageable);

    Optional<Transaction> findByIdAndUserId(UUID id, UUID userId);

    List<Transaction> findByUserId(UUID userId);

    @Modifying
    @Query("delete from Transaction t where t.user.id = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);

    /** Totals per kind + category for transactions with {@code from <= occurredAt < to}. */
    @Query("""
            select t.kind as kind, t.category as category, sum(t.amountHome) as total, count(t) as count
            from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
            group by t.kind, t.category
            """)
    List<CategoryTotal> totalsByCategory(
            @Param("userId") UUID userId, @Param("from") Instant from, @Param("to") Instant to);
}
