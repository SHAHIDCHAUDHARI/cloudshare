package com.fileshare.model;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "download_events", indexes = @Index(columnList = "file_id, downloaded_at"))
public class DownloadEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private SharedFile file;

    @Column(nullable = false)
    private UUID visitorId;

    @Column(name = "downloaded_at", nullable = false)
    private Instant downloadedAt;

    protected DownloadEvent() {}

    public DownloadEvent(SharedFile file, UUID visitorId, Instant downloadedAt) {
        this.file = file;
        this.visitorId = visitorId;
        this.downloadedAt = downloadedAt;
    }

    public UUID getVisitorId() { return visitorId; }
    public Instant getDownloadedAt() { return downloadedAt; }
}
