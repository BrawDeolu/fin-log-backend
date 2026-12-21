package com.finlog.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Ends every session of the user except the one with this token hash. */
    @Modifying
    @Query("update RefreshToken t set t.revokedAt = :now"
            + " where t.user.id = :userId and t.revokedAt is null and t.tokenHash <> :keepHash")
    void revokeOthersForUser(
            @Param("userId") UUID userId, @Param("keepHash") String keepHash, @Param("now") Instant now);

    @Modifying
    @Query("delete from RefreshToken t where t.user.id = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);

    @Modifying
    @Query("update RefreshToken t set t.revokedAt = :now where t.user.id = :userId and t.revokedAt is null")
    void revokeAllForUser(@Param("userId") UUID userId, @Param("now") Instant now);
}
