package com.twitterhub.dto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 從 gallery-dl 輸出解析出的單一貼文(尚未存入資料庫)。 */
public class FetchedTweet {
    public String tweetId;
    public String authorScreenName;
    /** 作者的顯示名稱(例如 "Andrej Karpathy")；來源沒提供是 null。 */
    public String authorDisplayName;
    /** 這則是引用推文時，被引用那則的 ID；不是引用推文是 null。 */
    public String quoteId;
    /** 非 null = 這筆是「被引用的貼文」本身(gallery-dl 開 quoted 時另外輸出)，值是引用它的人的帳號。 */
    public String quotedBy;
    public boolean retweet;
    public String retweetOfTweetId;
    public Instant postedAt;
    public Instant originalCreatedAt;
    public String inReplyToScreenName;
    public String text;
    public String permalink;

    // 互動數字(來源沒提供的是 null)
    public Long likeCount;
    public Long retweetCount;
    public Long replyCount;
    public Long quoteCount;
    public Long viewCount;
    public Long bookmarkCount;
    public List<FetchedMedia> media = new ArrayList<>();

    /**
     * 這則貼文在時間軸上「所屬帳號」的頭像網址——不管是不是轉推，outer.user 永遠是
     * 被追蹤的那個帳號本人，所以可以用它來抓帳號頭像，不受轉推影響。
     */
    public String timelineOwnerAvatarUrl;
}
