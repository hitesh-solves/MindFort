package com.mindfort.mindfort.repository;

import com.mindfort.mindfort.entity.ApprovalRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, String> {
    List<ApprovalRequest> findByRequesterIdOrderByCreatedAtDesc(String requesterId);
    List<ApprovalRequest> findByRequesterIdAndFeatureKeyAndStatusInOrderByCreatedAtDesc(
            String requesterId, String featureKey, List<ApprovalRequest.Status> statuses);
    long countByRequesterIdAndStatus(String requesterId, ApprovalRequest.Status status);
    Optional<ApprovalRequest> findByTokenHash(String tokenHash);
    void deleteByRequesterIdOrApproverId(String a, String b);
}
