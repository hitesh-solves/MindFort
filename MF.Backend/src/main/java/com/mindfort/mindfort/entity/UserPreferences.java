package com.mindfort.mindfort.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "user_preferences")
public class UserPreferences {

    @Id
    @Column(name = "user_id", length = 36, nullable = false)
    private String userId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId
    @JoinColumn(name = "user_id")
    private AppUser user;

    @Column(nullable = false, length = 2000)
    private String togglesJson = "{}";

    @Column(nullable = false, length = 32)
    private String partnerMode = "";

    @Column(nullable = false, length = 255)
    private String partnerEmail = "";

    @Column(length = 1000)
    private String pendingFriendJson;

    @Column(nullable = false, length = 2000)
    private String pendingDelayJson = "{}";

    @Column(nullable = false, length = 80)
    private String screenMsg = "This page is blocked.";

    @Column(nullable = false)
    private int screenCount = 3;

    @Column(nullable = false, length = 500)
    private String screenRedirect = "";

    /** Monotonic version of the effective rule set consumed by device clients. */
    @Column(nullable = false)
    private long ruleVersion = 1L;

    @Column
    private java.time.Instant uninstallProtectionStartedAt;

    @Column
    private java.time.Instant uninstallProtectionExpiresAt;

    /**
     * How long the owner must wait (after typing a randomised confirmation) before
     * Uninstall Protection may be turned off in "Myself" mode. Configurable; the delay is
     * measured with server time so it cannot be bypassed by a refresh or a clock change.
     */
    @Column(nullable = false)
    private int uninstallDisableWaitMinutes = 1440;

    /** Serialised pending self-service uninstall-disable request (challenge hash + unlock time). */
    @Column(length = 1000)
    private String pendingSelfUninstallJson;

    /**
     * Optional waiting period (minutes) enforced AFTER partner approval in Friend mode.
     * Nullable so ddl-auto=update safely adds it; NULL means 0 minutes.
     */
    @Column(name = "friend_approval_wait_minutes")
    private Integer friendApprovalWaitMinutes;

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public AppUser getUser() { return user; }
    public void setUser(AppUser user) { this.user = user; }

    public String getTogglesJson() { return togglesJson; }
    public void setTogglesJson(String togglesJson) { this.togglesJson = togglesJson; }

    public String getPartnerMode() { return partnerMode; }
    public void setPartnerMode(String partnerMode) { this.partnerMode = partnerMode; }

    public String getPartnerEmail() { return partnerEmail; }
    public void setPartnerEmail(String partnerEmail) { this.partnerEmail = partnerEmail; }

    public String getPendingFriendJson() { return pendingFriendJson; }
    public void setPendingFriendJson(String pendingFriendJson) { this.pendingFriendJson = pendingFriendJson; }

    public String getPendingDelayJson() { return pendingDelayJson; }
    public void setPendingDelayJson(String pendingDelayJson) { this.pendingDelayJson = pendingDelayJson; }

    public String getScreenMsg() { return screenMsg; }
    public void setScreenMsg(String screenMsg) { this.screenMsg = screenMsg; }

    public int getScreenCount() { return screenCount; }
    public void setScreenCount(int screenCount) { this.screenCount = screenCount; }

    public String getScreenRedirect() { return screenRedirect; }
    public void setScreenRedirect(String screenRedirect) { this.screenRedirect = screenRedirect; }

    public long getRuleVersion() { return ruleVersion; }
    public void setRuleVersion(long ruleVersion) { this.ruleVersion = ruleVersion; }

    public java.time.Instant getUninstallProtectionStartedAt() { return uninstallProtectionStartedAt; }
    public void setUninstallProtectionStartedAt(java.time.Instant value) { uninstallProtectionStartedAt = value; }
    public java.time.Instant getUninstallProtectionExpiresAt() { return uninstallProtectionExpiresAt; }
    public void setUninstallProtectionExpiresAt(java.time.Instant value) { uninstallProtectionExpiresAt = value; }

    public int getUninstallDisableWaitMinutes() { return uninstallDisableWaitMinutes; }
    public void setUninstallDisableWaitMinutes(int value) { uninstallDisableWaitMinutes = value; }

    public String getPendingSelfUninstallJson() { return pendingSelfUninstallJson; }
    public void setPendingSelfUninstallJson(String value) { pendingSelfUninstallJson = value; }

    public int getFriendApprovalWaitMinutes() { return friendApprovalWaitMinutes == null ? 0 : Math.max(0, friendApprovalWaitMinutes); }
    public void setFriendApprovalWaitMinutes(Integer value) { friendApprovalWaitMinutes = value; }
}
