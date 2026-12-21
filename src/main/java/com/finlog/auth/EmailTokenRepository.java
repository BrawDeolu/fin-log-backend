package com.finlog.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EmailTokenRepository extends JpaRepository<EmailToken, UUID> {

    @Modifying
    @Query("delete from EmailToken t where t.user.id = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);

    Optional<EmailToken> findByTokenHashAndPurpose(String tokenHash, EmailToken.Purpose purpose);

    Optional<EmailToken> findFirstByUserIdAndPurposeOrderByCreatedAtDesc(UUID userId, EmailToken.Purpose purpose);
}
