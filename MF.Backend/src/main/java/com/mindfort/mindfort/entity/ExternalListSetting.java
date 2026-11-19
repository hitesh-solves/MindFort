package com.mindfort.mindfort.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Persistent, global enablement override for an attributed external list source. */
@Entity
@Table(name = "external_list_settings")
public class ExternalListSetting {

    @Id
    @Column(nullable = false, length = 32)
    private String sourceId;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false)
    private Instant updatedAt;

    public ExternalListSetting() {
    }

    public ExternalListSetting(String sourceId, boolean enabled) {
        this.sourceId = sourceId;
        this.enabled = enabled;
        this.updatedAt = Instant.now();
    }

    public String getSourceId() { return sourceId; }
    public void setSourceId(String sourceId) { this.sourceId = sourceId; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
