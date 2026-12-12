package com.mindfort.mindfort.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Server-authoritative state for Myself confirmation challenges and waiting periods
 * across protected actions (uninstall disable, logout, mode switch, toggles, blocklist,
 * schedules). Persisted in the database so browser refreshes, multiple tabs, restarts,
 * and client clock changes cannot reset or shorten waiting periods.
 */
@Entity
@Table(name = "protected_action_states", indexes = {
        @Index(name = "idx_protected_action_user_key", columnList = "user_id,action_key")
})
public class ProtectedActionState {

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "action_key", nullable = false, length = 80)
    private String actionKey;

    /** SHA-256 hex of the exact confirmation phrase (never stored in plaintext). */
    @Column(name = "challenge_hash", length = 128)
    private String challengeHash;

    /** Last template index used so consecutive phrases vary in structure. */
    @Column(name = "last_template_idx")
    private Integer lastTemplateIdx;

    @Column(nullable = false)
    private boolean confirmed = false;

    @Column
    private Instant confirmedAt;

    @Column(nullable = false)
    private Instant issuedAt;

    @Column(nullable = false)
    private Instant unlockAt;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private boolean used = false;

    @PrePersist
    void prePersist() {
        if (id == null) id = UUID.randomUUID().toString();
        if (issuedAt == null) issuedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getActionKey() { return actionKey; }
    public void setActionKey(String actionKey) { this.actionKey = actionKey; }
    public String getChallengeHash() { return challengeHash; }
    public void setChallengeHash(String challengeHash) { this.challengeHash = challengeHash; }
    public Integer getLastTemplateIdx() { return lastTemplateIdx; }
    public void setLastTemplateIdx(Integer lastTemplateIdx) { this.lastTemplateIdx = lastTemplateIdx; }
    public boolean isConfirmed() { return confirmed; }
    public void setConfirmed(boolean confirmed) { this.confirmed = confirmed; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public void setConfirmedAt(Instant confirmedAt) { this.confirmedAt = confirmedAt; }
    public Instant getIssuedAt() { return issuedAt; }
    public void setIssuedAt(Instant issuedAt) { this.issuedAt = issuedAt; }
    public Instant getUnlockAt() { return unlockAt; }
    public void setUnlockAt(Instant unlockAt) { this.unlockAt = unlockAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public boolean isUsed() { return used; }
    public void setUsed(boolean used) { this.used = used; }
}
