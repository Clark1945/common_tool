package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;

/** 追蹤組裡一則貼文(原創或引用推文)。 */
@Entity
@Table(name = "feed_post",
        uniqueConstraints = @UniqueConstraint(columnNames = {"account_id", "tweetId"}),
        indexes = @Index(columnList = "account_id, postedAt"))
public class FeedPost {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private FeedAccount account;

    @Column(nullable = false, length = 50)
    private String tweetId;

    @Column(nullable = false)
    private Instant postedAt;

    @Column(nullable = false, length = 8000)
    private String text;

    @Column(length = 300)
    private String permalink;

    // 互動數字(來源沒提供是 null)；重新抓到時會更新成最新值
    private Long likeCount;
    private Long retweetCount;
    private Long replyCount;
    private Long quoteCount;
    private Long viewCount;
    private Long bookmarkCount;

    /** 圖片原始網址與本地路徑，一行一張、順序對應；下載失敗的那一行路徑是空的。 */
    @Column(length = 4000)
    private String imageUrls;
    @Column(length = 4000)
    private String imagePaths;

    /** 有影片或 GIF(不下載，頁面上提示到原貼文看)。 */
    private boolean hasVideo;

    // 引用推文：被引用貼文的內容(抓得到才有)
    @Column(length = 50)
    private String quotedTweetId;
    @Column(length = 100)
    private String quotedAuthor;
    @Column(length = 200)
    private String quotedAuthorName;
    @Column(length = 8000)
    private String quotedText;
    @Column(length = 300)
    private String quotedPermalink;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public FeedAccount getAccount() { return account; }
    public void setAccount(FeedAccount account) { this.account = account; }
    public String getTweetId() { return tweetId; }
    public void setTweetId(String tweetId) { this.tweetId = tweetId; }
    public Instant getPostedAt() { return postedAt; }
    public void setPostedAt(Instant postedAt) { this.postedAt = postedAt; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getPermalink() { return permalink; }
    public void setPermalink(String permalink) { this.permalink = permalink; }
    public Long getLikeCount() { return likeCount; }
    public void setLikeCount(Long v) { this.likeCount = v; }
    public Long getRetweetCount() { return retweetCount; }
    public void setRetweetCount(Long v) { this.retweetCount = v; }
    public Long getReplyCount() { return replyCount; }
    public void setReplyCount(Long v) { this.replyCount = v; }
    public Long getQuoteCount() { return quoteCount; }
    public void setQuoteCount(Long v) { this.quoteCount = v; }
    public Long getViewCount() { return viewCount; }
    public void setViewCount(Long v) { this.viewCount = v; }
    public Long getBookmarkCount() { return bookmarkCount; }
    public void setBookmarkCount(Long v) { this.bookmarkCount = v; }
    public String getImageUrls() { return imageUrls; }
    public void setImageUrls(String imageUrls) { this.imageUrls = imageUrls; }
    public String getImagePaths() { return imagePaths; }
    public void setImagePaths(String imagePaths) { this.imagePaths = imagePaths; }
    public boolean isHasVideo() { return hasVideo; }
    public void setHasVideo(boolean hasVideo) { this.hasVideo = hasVideo; }
    public String getQuotedTweetId() { return quotedTweetId; }
    public void setQuotedTweetId(String v) { this.quotedTweetId = v; }
    public String getQuotedAuthor() { return quotedAuthor; }
    public void setQuotedAuthor(String v) { this.quotedAuthor = v; }
    public String getQuotedAuthorName() { return quotedAuthorName; }
    public void setQuotedAuthorName(String v) { this.quotedAuthorName = v; }
    public String getQuotedText() { return quotedText; }
    public void setQuotedText(String v) { this.quotedText = v; }
    public String getQuotedPermalink() { return quotedPermalink; }
    public void setQuotedPermalink(String v) { this.quotedPermalink = v; }
    public Instant getCreatedAt() { return createdAt; }
}
