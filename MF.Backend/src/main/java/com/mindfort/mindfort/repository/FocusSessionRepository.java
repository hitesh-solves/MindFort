package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.FocusSession;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface FocusSessionRepository extends JpaRepository<FocusSession, String> {
    Optional<FocusSession> findFirstByUserIdAndActiveTrueAndEndTimeGreaterThan(String userId, long now);
    List<FocusSession> findByUserIdAndActiveTrue(String userId);
    List<FocusSession> findByActiveTrueAndEndTimeLessThan(long now);
    void deleteByUserId(String userId);
}
