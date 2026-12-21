package com.finlog.notification;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationSettingsRepository extends JpaRepository<NotificationSettings, UUID> {

    @Modifying
    @Query("delete from NotificationSettings n where n.userId = :userId")
    void deleteAllForUser(@Param("userId") UUID userId);
}
