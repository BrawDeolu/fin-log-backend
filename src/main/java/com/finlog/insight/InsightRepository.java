package com.finlog.insight;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InsightRepository extends JpaRepository<Insight, UUID> {

    List<Insight> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Optional<Insight> findByIdAndUserId(UUID id, UUID userId);

    @Modifying
    @Query("delete from Insight i where i.user.id = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);
}
