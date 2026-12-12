package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.ProtectedActionState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProtectedActionStateRepository extends JpaRepository<ProtectedActionState, String> {
    Optional<ProtectedActionState> findFirstByUserIdAndActionKeyAndUsedFalseOrderByIssuedAtDesc(
            String userId, String actionKey);
    List<ProtectedActionState> findByUserIdAndUsedFalse(String userId);
    void deleteByUserId(String userId);
}
