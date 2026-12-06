package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * 一個「追蹤組」：把幾個 X 帳號的貼文整串收進來，用推特的樣子瀏覽(例如「AI 發展研討組」)。
 * 跟相簿的差別：相簿只收符合關鍵字貼文的圖片，追蹤組收的是帳號的完整貼文(原創與引用推文，不含轉推和回覆)。
 */
@Entity
@Table(name = "feed_group")
public class FeedGroup {

    public enum SyncStatus { OK, ERROR, RATE_LIMITED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 50)
    private String slug;

    @Column(nullable = false, length = 100)
    private String name;

    /** 往回收集幾天內的貼文 */
    private int lookbackDays = 365;

    private boolean enabled = true;

    /**
     * 英文單字查詢(滑鼠指到單字顯示中文與發音)要不要開。用 Boolean：新增欄位前就存在的資料列是 null，視為關閉。
     */
    private Boolean wordLookup = false;

    /**
     * 每天(台北時間)最多留幾則貼文：量太大的組(快訊、通訊社)只留互動最高的幾則，其餘刪掉。null 或 0 = 不限。
     * 用 Integer：新增欄位前就存在的資料列是 null，視為不限。
     */
    private Integer dailyLimit;

    /** 同一天裡，每個帳號最多留幾則(避免被單一高產量帳號占滿)。null 或 0 = 不限。 */
    private Integer perAccountLimit;

    private Instant lastSyncAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SyncStatus lastSyncStatus;

    @Column(length = 500)
    private String lastSyncError;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public int getLookbackDays() { return lookbackDays; }
    public void setLookbackDays(int lookbackDays) { this.lookbackDays = lookbackDays; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isWordLookup() { return Boolean.TRUE.equals(wordLookup); }
    public void setWordLookup(boolean wordLookup) { this.wordLookup = wordLookup; }
    public int getDailyLimit() { return dailyLimit == null ? 0 : dailyLimit; }
    public void setDailyLimit(Integer dailyLimit) { this.dailyLimit = dailyLimit; }
    public int getPerAccountLimit() { return perAccountLimit == null ? 0 : perAccountLimit; }
    public void setPerAccountLimit(Integer perAccountLimit) { this.perAccountLimit = perAccountLimit; }
    public Instant getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(Instant lastSyncAt) { this.lastSyncAt = lastSyncAt; }
    public SyncStatus getLastSyncStatus() { return lastSyncStatus; }
    public void setLastSyncStatus(SyncStatus lastSyncStatus) { this.lastSyncStatus = lastSyncStatus; }
    public String getLastSyncError() { return lastSyncError; }
    public void setLastSyncError(String lastSyncError) { this.lastSyncError = lastSyncError; }
    public Instant getCreatedAt() { return createdAt; }
}
