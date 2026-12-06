package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 一本「相簿」(收藏集)：從某個 X 帳號收集內文含指定關鍵字的貼文圖片。
 * 要新增別的作品，只需要多一筆(換帳號、換關鍵字)，抓取與頁面都不用改程式。
 */
@Entity
@Table(name = "photo_collection", uniqueConstraints = @UniqueConstraint(columnNames = "slug"))
public class PhotoCollection {

    public enum SyncStatus { OK, ERROR, RATE_LIMITED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 網址用的代號，例如 stellasora */
    @Column(nullable = false, length = 50)
    private String slug;

    @Column(nullable = false, length = 100)
    private String name;

    /** 來源 X 帳號(不含 @) */
    @Column(nullable = false, length = 100)
    private String sourceScreenName;

    /** 關鍵字規則，一行一條；貼文內文符合其中任何一條就收。一條規則內用 && 連接多個詞，表示這些詞都要含 */
    @Column(nullable = false, length = 2000)
    private String keywords;

    /** 往回收集幾天內的貼文 */
    private int lookbackDays = 730;

    /**
     * 這本相簿收什麼媒體：null 或 PHOTO = 圖片(預設，舊資料列新增欄位前是 null)；VIDEO = 影片(下載 mp4)。
     * 一本相簿只收一種，圖片與影片分開放。
     */
    @Column(length = 10)
    private String mediaKind;

    /**
     * 固定的起算日(台北時間當天 00:00 起算)；有設定時優先於 lookbackDays，起點不會隨時間往後滑。
     * 用在「只抓某一年」這類需求。舊資料列新增欄位為 null，表示沿用 lookbackDays。
     */
    private LocalDate fixedSince;

    private boolean enabled = true;

    /** 第一次完整回補是否已經跑完(被限流中斷的話維持 false，下次繼續) */
    private boolean backfillDone = false;

    /**
     * 搜尋補抓進度(媒體時間線回溯不到的舊貼文，改用搜尋分段補)：
     * 下一個要搜尋的區段起日、整體終日(不含)、區段內下一個關鍵字的索引。補完或沒在補時全為 null。
     * 被限流中斷後靠它從中斷處繼續，不重搜已完成的區段。用 Integer 讓既有資料列(新增欄位為 null)也能升級。
     */
    private LocalDate searchFrom;
    private LocalDate searchUntil;
    private Integer searchKeywordIndex;
    /** 非 null = 這次搜尋補抓只搜這一條規則(新增規則要補歷史時用，不用把舊規則全部重搜) */
    private Integer searchOnlyKeywordIndex;

    private Instant lastSyncAt;
    private Instant lastSuccessAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SyncStatus lastSyncStatus;

    @Column(length = 500)
    private String lastSyncError;

    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** 規則行尾加這個標記 = 命中這條規則的貼文若有多張圖，只收第一張(例如「【艦船紹介】::first」)。 */
    public static final String FIRST_IMAGE_ONLY = "::first";

    /** 規則本體(已去掉行尾的 ::first 標記)；搜尋、比對、顯示、命中紀錄都用這個。 */
    public List<String> keywordList() {
        return rawRules().stream().map(PhotoCollection::ruleBody).toList();
    }

    /** 標了 ::first 的規則(本體)：這些規則命中的貼文只收第一張圖。 */
    public Set<String> firstImageOnlyRules() {
        return rawRules().stream().filter(r -> r.endsWith(FIRST_IMAGE_ONLY)).map(PhotoCollection::ruleBody)
                .collect(Collectors.toSet());
    }

    private List<String> rawRules() {
        return Arrays.stream(keywords.split("\\R")).map(String::strip).filter(k -> !k.isEmpty()).toList();
    }

    static String ruleBody(String rule) {
        return rule.endsWith(FIRST_IMAGE_ONLY)
                ? rule.substring(0, rule.length() - FIRST_IMAGE_ONLY.length()).strip() : rule;
    }

    /** 這本相簿要收的媒體類型。 */
    public MediaType wantedMedia() {
        return "VIDEO".equalsIgnoreCase(mediaKind) ? MediaType.VIDEO : MediaType.PHOTO;
    }

    public String getMediaKind() { return mediaKind; }
    public void setMediaKind(String mediaKind) { this.mediaKind = mediaKind; }
    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSourceScreenName() { return sourceScreenName; }
    public void setSourceScreenName(String v) { this.sourceScreenName = v; }
    public String getKeywords() { return keywords; }
    public void setKeywords(String keywords) { this.keywords = keywords; }
    public int getLookbackDays() { return lookbackDays; }
    public void setLookbackDays(int lookbackDays) { this.lookbackDays = lookbackDays; }
    public LocalDate getFixedSince() { return fixedSince; }
    public void setFixedSince(LocalDate fixedSince) { this.fixedSince = fixedSince; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isBackfillDone() { return backfillDone; }
    public void setBackfillDone(boolean backfillDone) { this.backfillDone = backfillDone; }
    public LocalDate getSearchFrom() { return searchFrom; }
    public void setSearchFrom(LocalDate v) { this.searchFrom = v; }
    public LocalDate getSearchUntil() { return searchUntil; }
    public void setSearchUntil(LocalDate v) { this.searchUntil = v; }
    public Integer getSearchOnlyKeywordIndex() { return searchOnlyKeywordIndex; }
    public void setSearchOnlyKeywordIndex(Integer v) { this.searchOnlyKeywordIndex = v; }
    public Integer getSearchKeywordIndex() { return searchKeywordIndex; }
    public void setSearchKeywordIndex(Integer v) { this.searchKeywordIndex = v; }
    public Instant getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(Instant v) { this.lastSyncAt = v; }
    public Instant getLastSuccessAt() { return lastSuccessAt; }
    public void setLastSuccessAt(Instant v) { this.lastSuccessAt = v; }
    public SyncStatus getLastSyncStatus() { return lastSyncStatus; }
    public void setLastSyncStatus(SyncStatus v) { this.lastSyncStatus = v; }
    public String getLastSyncError() { return lastSyncError; }
    public void setLastSyncError(String v) { this.lastSyncError = v; }
    public Instant getCreatedAt() { return createdAt; }
}
