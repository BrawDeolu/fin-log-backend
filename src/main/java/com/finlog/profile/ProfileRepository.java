package com.finlog.profile;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProfileRepository extends JpaRepository<Profile, UUID> {

    Optional<Profile> findByUserId(UUID userId);

    /** Just the photo key, so no managed Profile is left in the session when the rows are bulk-deleted. */
    @Query("select p.avatarKey from Profile p where p.user.id = :userId and p.avatarKey is not null")
    Optional<String> findAvatarKeyByUserId(@Param("userId") UUID userId);

    @Modifying
    @Query("delete from Profile p where p.user.id = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);
}
