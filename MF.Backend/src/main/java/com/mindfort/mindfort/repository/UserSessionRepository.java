package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.UserSession;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserSessionRepository extends JpaRepository<UserSession, String> {
    @EntityGraph(attributePaths = "user")
    Optional<UserSession> findByTokenAndExpiresAtAfter(String token, Instant now);
    List<UserSession> findByUserId(String userId);
    void deleteByUserId(String userId);
    long deleteByExpiresAtBefore(Instant now);
}
