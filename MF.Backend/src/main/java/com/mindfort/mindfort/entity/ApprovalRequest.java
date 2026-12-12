package com.mindfort.mindfort.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "approval_requests")
public class ApprovalRequest {

    /**
     * Approval lifecycle. CONSUMED is a legacy alias for EXECUTED (kept so old rows still
     * read correctly). Nothing is executed while PENDING; only APPROVED rows may run, once.
     */
    public enum Status { PENDING, APPROVED, REJECTED, CONSUMED, EXPIRED, EXECUTED, FAILED }

    /** What the requester is asking permission to do. Action- and resource-specific. */
    public enum Action { UNINSTALL_DISABLE, PARTNER_REMOVE, BLOCKLIST_DELETE, FEATURE_DISABLE, LOGOUT, MODE_SWITCH }

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "requester_id", nullable = false, length = 36)
    private String requesterId;

    @Column(name = "approver_id", length = 36)
    private String approverId;

    @Column(name = "approver_email", length = 320)
    private String approverEmail;

    @Column(nullable = false, length = 120)
    private String featureLabel;

    @Column(length = 60)
    private String featureKey;

    /** Snapshot of the requester's email so an audit trail survives account changes. */
    @Column(name = "requester_email", length = 320)
    private String requesterEmail;

    /** The specific action this approval authorizes. */
    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", length = 32, columnDefinition = "varchar(32)")
    private Action actionType;

    /** The exact resource the action applies to (rule id, blocklist value, partner email). */
    @Column(name = "target_resource_id", length = 128)
    private String targetResourceId;

    @Column(name = "target_resource_type", length = 40)
    private String targetResourceType;

    @Column(name = "token_hash", nullable = false, length = 128)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, columnDefinition = "varchar(32)")
    private Status status = Status.PENDING;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column
    private Instant respondedAt;

    /** When the approved action actually ran (audit trail). */
    @Column
    private Instant executedAt;

    /** Server timestamp before which an approved action cannot be executed (waiting period). */
    @Column(name = "execute_after")
    private Instant executeAfter;

    /** Non-sensitive reason recorded when an approved action fails (audit trail). */
    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getRequesterId() { return requesterId; }
    public void setRequesterId(String requesterId) { this.requesterId = requesterId; }
    public String getApproverId() { return approverId; }
    public void setApproverId(String approverId) { this.approverId = approverId; }
    public String getApproverEmail() { return approverEmail; }
    public void setApproverEmail(String approverEmail) { this.approverEmail = approverEmail; }
    public String getFeatureLabel() { return featureLabel; }
    public void setFeatureLabel(String featureLabel) { this.featureLabel = featureLabel; }
    public String getFeatureKey() { return featureKey; }
    public void setFeatureKey(String featureKey) { this.featureKey = featureKey; }
    public String getRequesterEmail() { return requesterEmail; }
    public void setRequesterEmail(String requesterEmail) { this.requesterEmail = requesterEmail; }
    public Action getActionType() { return actionType; }
    public void setActionType(Action actionType) { this.actionType = actionType; }
    public String getTargetResourceId() { return targetResourceId; }
    public void setTargetResourceId(String targetResourceId) { this.targetResourceId = targetResourceId; }
    public String getTargetResourceType() { return targetResourceType; }
    public void setTargetResourceType(String targetResourceType) { this.targetResourceType = targetResourceType; }
    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant executedAt) { this.executedAt = executedAt; }
    public Instant getExecuteAfter() { return executeAfter; }
    public void setExecuteAfter(Instant executeAfter) { this.executeAfter = executeAfter; }
    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getRespondedAt() { return respondedAt; }
    public void setRespondedAt(Instant respondedAt) { this.respondedAt = respondedAt; }

    @PrePersist
    void prePersist() {
        if (id == null) id = java.util.UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
