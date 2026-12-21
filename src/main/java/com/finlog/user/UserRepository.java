package com.finlog.user;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleId(String googleId);

    boolean existsByEmail(String email);

    /** Everyone with the viewer or admin role, most recently added first. */
    @Query("select u from User u where u.role <> 'user' order by coalesce(u.roleUpdatedAt, u.createdAt) desc")
    List<User> findTeam();
}
