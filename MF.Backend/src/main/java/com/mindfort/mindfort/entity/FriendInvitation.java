package com.mindfort.mindfort.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "friend_invitations")
public class FriendInvitation {

    /**
     * Full relationship lifecycle. REMOVAL_PENDING means one side has asked to end the
     * connection and the other side must approve; REMOVED is the terminal "ended" state;
     * EXPIRED covers invitations whose token lapsed. REVOKED is retained for rows created
     * by earlier versions and is treated exactly like REMOVED.
     */
    public enum Status { PENDING, ACCEPTED, REJECTED, REVOKED, REMOVAL_PENDING, REMOVED, EXPIRED }

    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inviter_id", nullable = false)
    private AppUser inviter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invitee_id", nullable = false)
    private AppUser invitee;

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
    public AppUser getInvitee() { return invitee; }
    public void setInvitee(AppUser invitee) { this.invitee = invitee; }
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
