package com.twitterhub.service;

import com.twitterhub.entity.PhotoCollection;
import com.twitterhub.repository.PhotoCollectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** 啟動時建立預設相簿(不存在才建)；之後要加別的作品，在這裡多一行 ensure(...) 或直接在資料庫新增 PhotoCollection。 */
@Component
public class CollectionSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CollectionSeeder.class);

    /** 各相簿共用的關鍵字：內文含其中任一個才收 */
    private static final String ILLUST_KEYWORDS = "描き下ろしイラスト\nお祝いイラスト\n壁紙配布";

    private final PhotoCollectionRepository repository;

    public CollectionSeeder(PhotoCollectionRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensure("stellasora", "星塔旅人相簿", "StellaSoraJP", ILLUST_KEYWORDS, 730);
        ensure("bluearchive", "蔚藍檔案相簿", "Blue_ArchiveJP", ILLUST_KEYWORDS, 730);
        ensure("endfield", "明日方舟：終末地相簿", "AKEndfieldJP", "特別スカウト&&開催中&&提供割合がアップ", 365);
        ensure("arknights", "明日方舟相簿", "ArknightsStaff", "コーデ紹介", 1460);
        // 碧藍航線：固定從 2019-01-01 起(2019～2026 八年)，下列任一條符合就收
        ensureSince("azurlane", "碧藍航線相簿", "azurlane_staff", String.join("\n",
                "【艦船紹介】::first",   // 多張圖只收第一張
                "【着せ替え】&&!常設実装&&!復刻販売&&!新規着せ替えはショップにて販売開始&&!販売期間",   // 這幾句出現的貼文除外
                "【スポーツの日】||海の日||文化の日||【もうすぐ4周年】||【カウントダウンイラスト】||【カウントダウン】||【改造】",   // || = 同一個類別的多個選項
                "【記念イラスト】",
                "只今メンテナンスは終了しました！",
                "【ケッコン】"), java.time.LocalDate.of(2019, 1, 1));
        // 碧藍航線影片：2021-01-01 起，內文含【着せ替え】的貼文裡的影片(mp4)；圖片與影片分開放，所以另開一本
        create("azurlane-video", "碧藍航線影片相簿", "azurlane_staff", "【着せ替え】", 365,
                java.time.LocalDate.of(2021, 1, 1), "VIDEO");
    }

    private void ensure(String slug, String name, String screenName, String keywords, int lookbackDays) {
        create(slug, name, screenName, keywords, lookbackDays, null);
    }

    /** 固定起算日(不隨時間滑動)的相簿；lookbackDays 只是備用值。 */
    private void ensureSince(String slug, String name, String screenName, String keywords, java.time.LocalDate since) {
        create(slug, name, screenName, keywords, 365, since);
    }

    private void create(String slug, String name, String screenName, String keywords, int lookbackDays,
                        java.time.LocalDate fixedSince) {
        create(slug, name, screenName, keywords, lookbackDays, fixedSince, null);
    }

    private void create(String slug, String name, String screenName, String keywords, int lookbackDays,
                        java.time.LocalDate fixedSince, String mediaKind) {
        if (repository.findBySlug(slug).isPresent()) {
            return;
        }
        PhotoCollection c = new PhotoCollection();
        c.setSlug(slug);
        c.setName(name);
        c.setSourceScreenName(screenName);
        c.setKeywords(keywords);
        c.setLookbackDays(lookbackDays);
        c.setFixedSince(fixedSince);
        c.setMediaKind(mediaKind);
        repository.save(c);
        log.info("已建立預設相簿「{}」(來源 @{})", c.getName(), c.getSourceScreenName());
    }
}
