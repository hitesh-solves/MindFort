package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.ApprovalRequest;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, String> {
    List<ApprovalRequest> findByRequesterIdOrderByCreatedAtDesc(String requesterId);
    List<ApprovalRequest> findByRequesterIdAndFeatureKeyAndStatusInOrderByCreatedAtDesc(
            String requesterId, String featureKey, List<ApprovalRequest.Status> statuses);
    List<ApprovalRequest> findByRequesterIdAndActionTypeAndTargetResourceIdAndStatusInOrderByCreatedAtDesc(
            String requesterId, ApprovalRequest.Action actionType, String targetResourceId,
            List<ApprovalRequest.Status> statuses);
    List<ApprovalRequest> findByRequesterIdAndStatus(String requesterId, ApprovalRequest.Status status);
    List<ApprovalRequest> findByRequesterIdAndStatusOrderByCreatedAtDesc(String requesterId, ApprovalRequest.Status status);
    long countByRequesterIdAndStatus(String requesterId, ApprovalRequest.Status status);
    long countByRequesterIdAndStatusAndExpiresAtAfter(String requesterId, ApprovalRequest.Status status, Instant now);
    long countByRequesterIdAndCreatedAtAfter(String requesterId, Instant since);
    Optional<ApprovalRequest> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ApprovalRequest a where a.tokenHash = :tokenHash")
    Optional<ApprovalRequest> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    void deleteByRequesterIdOrApproverId(String a, String b);
}
