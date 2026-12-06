package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

/** 追蹤組裡的一個 X 帳號。 */
@Entity
@Table(name = "feed_account",
        uniqueConstraints = @UniqueConstraint(columnNames = {"group_id", "screenName"}))
public class FeedAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id")
    private FeedGroup group;

    /** 帳號(不含 @) */
    @Column(nullable = false, length = 100)
    private String screenName;

    @Column(length = 200)
    private String displayName;

    @Column(length = 500)
    private String avatarUrl;

    private boolean enabled = true;

    /**
     * 已經抓完到這一天(不含，台北日期)的貼文；null = 還沒開始。回補被限流中斷時靠它從中斷處繼續，
     * 之後的增量同步從它往前多看幾天，補上當時可能漏掉或還在變動的互動數字。
     */
    private LocalDate coveredUntil;

    /** 最近一次完整追到今天(台北日期)的時間；排程用它判斷這一輪這個帳號抓過了沒。 */
    private Instant lastSyncedAt;

    public Long getId() { return id; }
    public FeedGroup getGroup() { return group; }
    public void setGroup(FeedGroup group) { this.group = group; }
    public String getScreenName() { return screenName; }
    public void setScreenName(String screenName) { this.screenName = screenName; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Instant getLastSyncedAt() { return lastSyncedAt; }
    public void setLastSyncedAt(Instant lastSyncedAt) { this.lastSyncedAt = lastSyncedAt; }
    public LocalDate getCoveredUntil() { return coveredUntil; }
    public void setCoveredUntil(LocalDate coveredUntil) { this.coveredUntil = coveredUntil; }
}
