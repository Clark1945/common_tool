package com.twitterhub.service;

import com.twitterhub.entity.FeedAccount;
import com.twitterhub.entity.FeedGroup;
import com.twitterhub.repository.FeedAccountRepository;
import com.twitterhub.repository.FeedGroupRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/** 啟動時建立預設的追蹤組與帳號(不存在才建)；要加帳號就在這裡多寫一個，或直接在資料庫新增。 */
@Component
public class FeedSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FeedSeeder.class);

    private final FeedGroupRepository groupRepository;
    private final FeedAccountRepository accountRepository;

    public FeedSeeder(FeedGroupRepository groupRepository, FeedAccountRepository accountRepository) {
        this.groupRepository = groupRepository;
        this.accountRepository = accountRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 從建立當天起算(lookbackDays = 0，不回補歷史)，之後每天同步一次，看他們當天說了什麼
        // 最後兩個數字：每天最多留幾則、同一帳號一天最多留幾則(0 = 不限)。量大的組只留互動最高的幾則
        ensure("ai-research", "AI 發展研討組", 0, true, 0, 0,
                List.of("karpathy", "simonw", "demishassabis", "OpenAI", "AnthropicAI", "ArtificialAnlys"));
        ensure("global-finance", "國際金融組", 0, true, 5, 2,
                List.of("financialjuice", "markets", "KobeissiLetter", "NickTimiraos", "jasonfurman", "federalreserve"));
        ensure("global-news", "國際新聞組", 0, true, 5, 2,
                List.of("Reuters", "Liveuamap", "Cen4infoRes", "BBCBreaking", "AP", "AFP"));
    }

    private void ensure(String slug, String name, int lookbackDays, boolean wordLookup, int dailyLimit,
                        int perAccountLimit, List<String> screenNames) {
        FeedGroup g = groupRepository.findBySlug(slug).orElseGet(() -> {
            FeedGroup created = new FeedGroup();
            created.setSlug(slug);
            created.setName(name);
            created.setLookbackDays(lookbackDays);
            created.setWordLookup(wordLookup);
            created.setDailyLimit(dailyLimit);
            created.setPerAccountLimit(perAccountLimit);
            log.info("已建立預設追蹤組「{}」", name);
            return groupRepository.save(created);
        });
        // 這些設定以程式為準(舊資料列新增欄位前是 null)
        if (g.isWordLookup() != wordLookup || g.getDailyLimit() != dailyLimit || g.getPerAccountLimit() != perAccountLimit) {
            g.setWordLookup(wordLookup);
            g.setDailyLimit(dailyLimit);
            g.setPerAccountLimit(perAccountLimit);
            groupRepository.save(g);
        }
        List<FeedAccount> existing = accountRepository.findByGroupIdOrderByIdAsc(g.getId());
        for (String screenName : screenNames) {
            if (existing.stream().noneMatch(a -> a.getScreenName().equalsIgnoreCase(screenName))) {
                FeedAccount a = new FeedAccount();
                a.setGroup(g);
                a.setScreenName(screenName);
                accountRepository.save(a);
                log.info("追蹤組「{}」加入 @{}", name, screenName);
            }
        }
    }
}
