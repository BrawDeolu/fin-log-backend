package com.finlog.insight;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InsightRepository extends JpaRepository<Insight, UUID> {

    List<Insight> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Optional<Insight> findByIdAndUserId(UUID id, UUID userId);
}
