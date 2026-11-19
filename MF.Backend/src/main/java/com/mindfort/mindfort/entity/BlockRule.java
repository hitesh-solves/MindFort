package com.mindfort.mindfort.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "block_rules", indexes = {
        @Index(name = "idx_block_rules_user", columnList = "user_id")
})
public class BlockRule {

    public enum ListType { BLOCK, WHITE }
    public enum ItemType { APP, SITE }

    @Id
    @Column(length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private AppUser user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ListType listType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ItemType itemType;

    @Column(nullable = false, length = 255)
    private String ruleValue;

    @Column(length = 64)
    private String category;

    /**
     * Disabled rules stay stored but are skipped by evaluation and device sync enforcement.
     * Nullable so pre-v2 rows (NULL) keep their previous behaviour: treated as enabled.
     */
    @Column
    private Boolean enabled;

    /** Lower values match first when several block rules could apply. NULL means default 100. */
    @Column
    private Integer priority;

    /** Provenance: USER for dashboard/client-created rules, CATEGORY or EXTERNAL for feed-derived rules. */
    @Column(length = 16)
    private String source;

    /** When true, keyword rules (entries without a dot) match whole words only. */
    @Column
    private Boolean matchWholeWord;

    /** Which enforcement clients apply this rule: all, android, windows or browser. NULL means all. */
    @Column(length = 16)
    private String deviceScope;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** NULL for rows created before rule model v2. */
    @Column
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID().toString();
        }
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    void preUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public AppUser getUser() { return user; }
    public void setUser(AppUser user) { this.user = user; }

    public ListType getListType() { return listType; }
    public void setListType(ListType listType) { this.listType = listType; }

    public ItemType getItemType() { return itemType; }
    public void setItemType(ItemType itemType) { this.itemType = itemType; }

    public String getRuleValue() { return ruleValue; }
    public void setRuleValue(String ruleValue) { this.ruleValue = ruleValue; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public boolean isEnabled() { return enabled == null || enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getPriority() { return priority == null ? 100 : priority; }
    public void setPriority(int priority) { this.priority = priority; }

    public String getSource() {
        return source == null || source.isBlank() ? "USER" : source;
    }
    public void setSource(String source) { this.source = source; }

    public boolean isMatchWholeWord() { return Boolean.TRUE.equals(matchWholeWord); }
    public void setMatchWholeWord(boolean matchWholeWord) { this.matchWholeWord = matchWholeWord; }

    public String getDeviceScope() {
        return deviceScope == null || deviceScope.isBlank() ? "all" : deviceScope;
    }
    public void setDeviceScope(String deviceScope) { this.deviceScope = deviceScope; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
