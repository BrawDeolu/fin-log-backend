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

    List<Transaction> findByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThanOrderByOccurredAtDesc(
            UUID userId, Instant from, Instant to, Pageable pageable);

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

    /** Everything that isn't income with {@code from <= occurredAt < to}, largest first in the main currency. */
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.kind <> 'income' and t.occurredAt >= :from and t.occurredAt < :to
            order by t.amountHome desc, t.occurredAt desc, t.id desc
            """)
    List<Transaction> largestExpenses(
            @Param("userId") UUID userId, @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);

    /** When the user's earliest entry happened; null when they have none. */
    @Query("select min(t.occurredAt) from Transaction t where t.user.id = :userId")
    Instant firstEntryAt(@Param("userId") UUID userId);

    boolean existsByUserId(UUID userId);

    /**
     * Filtered, newest first, keyset-paged: pass the last row's time and id as the cursor (a far-future time and
     * the highest id for the first page). Empty strings mean "no filter" so no parameter is ever null.
     */
    @Query("""
            select t from Transaction t
            where t.user.id = :userId and t.occurredAt >= :from and t.occurredAt < :to
              and (:kind = '' or t.kind = :kind)
              and (:category = '' or t.category = :category)
              and (:pattern = '' or lower(coalesce(t.merchant, '')) like :pattern or lower(coalesce(t.note, '')) like :pattern)
              and (t.occurredAt < :cursorAt or (t.occurredAt = :cursorAt and t.id < :cursorId))
            order by t.occurredAt desc, t.id desc
            """)
    List<Transaction> search(
            @Param("userId") UUID userId, @Param("from") Instant from, @Param("to") Instant to,
            @Param("kind") String kind, @Param("category") String category, @Param("pattern") String pattern,
            @Param("cursorAt") Instant cursorAt, @Param("cursorId") UUID cursorId, Pageable pageable);
}
