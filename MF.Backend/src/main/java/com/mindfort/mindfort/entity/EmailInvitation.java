package com.mindfort.mindfort.entity;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Email-based accountability invitation. Unlike FriendInvitation (which links
 * two existing AppUser rows), this supports inviting any email address —
 * including people who do not have a MindFort account yet. A secure, expiring
 * token opens a confirmation page; the status changes only after its POST action.
 */
@Entity
@Table(name = "email_invitations")
public class EmailInvitation {

    /**
     * Explicit lifecycle: CREATED (persisted, not yet emailed) → SENT (email accepted by
     * SMTP) → ACCEPTED / REJECTED. FAILED means the invitation email could not be sent and
     * the link was never delivered. EXPIRED is set when a link is used past its expiry.
     * PENDING is retained only for rows created before this model existed and is treated
     * exactly like SENT everywhere.
     */
    public enum Status { CREATED, SENT, PENDING, ACCEPTED, REJECTED, EXPIRED, FAILED, REVOKED }

    /** True while an invitation is still awaiting a response (SENT, or legacy PENDING). */
    public static boolean isOpen(Status status) {
        return status == Status.SENT || status == Status.PENDING;
    }

    @Id
    @Column(length = 48)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inviter_id", nullable = false)
    private AppUser inviter;

    @Column(nullable = false, length = 320)
    private String inviteeEmail;

    /** SHA-256 hex of the raw token sent in the email link. */
    @Column(nullable = false, length = 64)
    private String tokenHash;

    @Column(nullable = false)
    private Instant tokenExpiresAt;

    // columnDefinition pins the DDL type to text: a native ENUM column would freeze the
    // allowed labels at creation time and reject later lifecycle states (H2 error 22030).
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32, columnDefinition = "varchar(32)")
    private Status status = Status.PENDING;

    @Column(nullable = false)
    private Instant createdAt;

    @Column
    private Instant respondedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public AppUser getInviter() { return inviter; }
    public void setInviter(AppUser inviter) { this.inviter = inviter; }
    public String getInviteeEmail() { return inviteeEmail; }
    public void setInviteeEmail(String inviteeEmail) { this.inviteeEmail = inviteeEmail; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public Instant getTokenExpiresAt() { return tokenExpiresAt; }
    public void setTokenExpiresAt(Instant tokenExpiresAt) { this.tokenExpiresAt = tokenExpiresAt; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getRespondedAt() { return respondedAt; }
    public void setRespondedAt(Instant respondedAt) { this.respondedAt = respondedAt; }

    @PrePersist
    void prePersist() {
        if (id == null) id = java.util.UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
