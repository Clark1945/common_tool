package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;

/** 相簿裡的一張圖片(同一則貼文的多張圖各是一筆，用 imageIndex 區分)。 */
@Entity
@Table(name = "collection_image",
        uniqueConstraints = @UniqueConstraint(columnNames = {"collection_id", "tweetId", "imageIndex"}),
        indexes = @Index(columnList = "collection_id, postedAt"))
public class CollectionImage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_id", nullable = false)
    private PhotoCollection collection;

    @Column(nullable = false, length = 50)
    private String tweetId;

    @Column(nullable = false)
    private int imageIndex;

    @Column(nullable = false)
    private Instant postedAt;

    @Lob
    @Column(nullable = false)
    private String text;

    @Column(length = 300)
    private String permalink;

    /** 命中的關鍵字(之後想依類型篩選時用得到) */
    @Column(length = 100)
    private String matchedKeyword;

    @Column(nullable = false, length = 500)
    private String sourceUrl;

    /** 相對於 twitterhub.media.root-dir 的路徑，下載失敗為 null */
    @Column(length = 500)
    private String localPath;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DownloadStatus downloadStatus = DownloadStatus.PENDING;

    private Integer width;
    private Integer height;
    private Long fileSizeBytes;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public PhotoCollection getCollection() { return collection; }
    public void setCollection(PhotoCollection c) { this.collection = c; }
    public String getTweetId() { return tweetId; }
    public void setTweetId(String tweetId) { this.tweetId = tweetId; }
    public int getImageIndex() { return imageIndex; }
    public void setImageIndex(int imageIndex) { this.imageIndex = imageIndex; }
    public Instant getPostedAt() { return postedAt; }
    public void setPostedAt(Instant postedAt) { this.postedAt = postedAt; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getPermalink() { return permalink; }
    public void setPermalink(String permalink) { this.permalink = permalink; }
    public String getMatchedKeyword() { return matchedKeyword; }
    public void setMatchedKeyword(String v) { this.matchedKeyword = v; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
    public String getLocalPath() { return localPath; }
    public void setLocalPath(String localPath) { this.localPath = localPath; }
    public DownloadStatus getDownloadStatus() { return downloadStatus; }
    public void setDownloadStatus(DownloadStatus s) { this.downloadStatus = s; }
    public Integer getWidth() { return width; }
    public void setWidth(Integer width) { this.width = width; }
    public Integer getHeight() { return height; }
    public void setHeight(Integer height) { this.height = height; }
    public Long getFileSizeBytes() { return fileSizeBytes; }
    public void setFileSizeBytes(Long v) { this.fileSizeBytes = v; }
    public Instant getCreatedAt() { return createdAt; }
}
