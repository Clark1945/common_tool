package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.twitterhub.dto.FetchedMedia;
import com.twitterhub.dto.FetchedTweet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 以子行程呼叫 gallery-dl，用登入憑證(auth_token)抓取帳號的媒體時間線。
 *
 * 為什麼只用這條路：免登入的 syndication 端點對部分帳號會回傳「熱門版」而不是最新貼文(已移除)，
 * 登入後的媒體時間線經實測是依時間排序的最新貼文。
 *
 * 只使用 --dump-json 取得 metadata(貼文 ID、時間、文字、媒體網址)，不讓 gallery-dl 下載檔案；
 * 檔案仍由 {@link MediaDownloadService} 下載，這樣去重與儲存路徑規則維持一致。
 */
@Component
public class GalleryDlClient {

    private static final Logger log = LoggerFactory.getLogger(GalleryDlClient.class);

    private static final DateTimeFormatter GDL_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final XCredentialService credentialService;

    /** 最近一次 gallery-dl 的 stderr 結尾(已遮蔽 token)，只用來在搜尋沒有結果時留診斷訊息。 */
    private volatile String lastStderrTail = "";

    @Value("${twitterhub.gallerydl.executable:gallery-dl}")
    private String executable;

    /**
     * 搜尋補抓的附加條件(預設只排除轉推)。NONE = 什麼都不加。
     * 不能加 filter:images：X 搜尋對舊貼文的圖片標記不完整，加了會把一整批有圖的舊貼文濾掉
     * (實測 2020-01-10 的有圖貼文加了搜不到、拿掉就搜到)。「貼文有圖片」改在入庫時自己檢查。
     */
    @Value("${twitterhub.collection.search-filter:-filter:retweets}")
    private String searchFilter;

    /** 搜尋補抓的關鍵字是否加引號(精確比對)。 */
    @Value("${twitterhub.collection.search-quote:true}")
    private boolean searchQuote;

    /** 追蹤組搜尋的附加條件(預設排除轉推與回覆)；要診斷「某些帳號搜不到」時可以改這個，NONE = 不加。 */
    @Value("${twitterhub.feed.search-filter:-filter:retweets -filter:replies}")
    private String feedSearchFilter;

    /** 追蹤組搜尋用 X 搜尋的哪個分頁：latest(預設)、top、media。某些帳號用 latest 會搜不到時可改 top。 */
    @Value("${twitterhub.feed.search-results:latest}")
    private String feedSearchResults;

    public GalleryDlClient(XCredentialService credentialService) {
        this.credentialService = credentialService;
    }

    /** {@link #fetchMediaTimeline} 的結果；truncatedByRateLimit = 抓到一半被 X 限流，tweets 只是前半段。 */
    public record MediaTimelineResult(List<FetchedTweet> tweets, boolean truncatedByRateLimit) {
    }

    /**
     * 抓取某帳號「有媒體的貼文」時間線(https://x.com/帳號/media)，由新往舊抓到 since 為止(用 gallery-dl 的
     * post-filter + abort() 在貼文比 since 舊時中止)。比完整時間線有效率：不會被純文字貼文與轉推佔掉額度。
     * 被限流時回傳已抓到的前半段並標記 truncatedByRateLimit，由呼叫端決定要不要之後再補。
     *
     * @param pageSize       每個請求向 X 要幾則
     * @param timeoutSeconds 這次執行的逾時；回補多年歷史需要比日常抓取久
     * @throws AuthRequiredException 沒有憑證，或 X 拒絕了憑證
     * @throws GalleryDlException    gallery-dl 不存在、逾時、輸出無法解析等其他失敗
     */
    public MediaTimelineResult fetchMediaTimeline(String screenName, Instant since, int pageSize, long timeoutSeconds) {
        String url = "https://x.com/" + screenName + "/media";
        LocalDateTime cutoff = LocalDateTime.ofInstant(since, ZoneOffset.UTC);
        String filter = String.format("date >= datetime(%d, %d, %d) or abort()",
                cutoff.getYear(), cutoff.getMonthValue(), cutoff.getDayOfMonth());
        return credentialService.withCookieFile(cookieFile -> {
            List<String> cmd = new ArrayList<>(List.of(
                    executable, "--config-ignore",
                    "-o", "retweets=false",
                    "-o", "ratelimit=abort",
                    "-o", "limit=" + pageSize,
                    "--post-filter", filter,
                    "--dump-json",
                    "--cookies", cookieFile.toString(),
                    url));
            String output = exec(cmd, timeoutSeconds);
            ParseResult r = parse(output, screenName, true);
            return new MediaTimelineResult(r.tweets, r.rateLimited);
        });
    }

    /** 預設的搜尋附加條件：只排除轉推。不能加 filter:images，原因見 searchFilter 欄位的說明。 */
    static final String DEFAULT_SEARCH_FILTER = "-filter:retweets";
    static final String DEFAULT_FEED_FILTER = "-filter:retweets -filter:replies";

    /**
     * 組出 X 搜尋語法：from:帳號 "關鍵字" [附加條件] since:起 until:迄。
     * 規則可用 && 連接多個詞(都要含)，X 搜尋預設就是「且」。
     *
     * @param filter 附加條件，空字串 = 不加(例如要驗證 filter:images 會不會讓舊貼文搜不到)
     * @param quote  關鍵字是否加引號(精確比對)；false = 不加引號
     */
    static String buildSearchQuery(String screenName, String keyword, java.time.LocalDate since,
                                   java.time.LocalDate until, String filter, boolean quote) {
        // 規則用 || 連接多個選項 = X 搜尋的 (A OR B)：一個類別只要搜一次
        String[] alternatives = keyword.split("\\|\\|");
        if (alternatives.length > 1) {
            StringBuilder group = new StringBuilder();
            for (String alt : alternatives) {
                String part = buildTerms(alt, quote).strip();
                if (!part.isEmpty()) {
                    group.append(group.length() == 0 ? "" : " OR ").append(part.contains(" ") ? "(" + part + ")" : part);
                }
            }
            return finishQuery(screenName, "(" + group + ") ", since, until, filter);
        }
        return finishQuery(screenName, buildTerms(keyword, quote), since, until, filter);
    }

    private static String buildTerms(String keyword, boolean quote) {
        StringBuilder terms = new StringBuilder();
        for (String term : keyword.split("&&")) {
            if (term.isBlank()) {
                continue;
            }
            if (term.strip().startsWith("!")) {     // 不可含的詞：X 搜尋用 -"詞"
                String banned = term.strip().substring(1).strip();
                if (!banned.isEmpty()) {
                    terms.append(quote ? "-\"" + banned + "\" " : "-" + banned + " ");
                }
                continue;
            }
            if (quote) {
                terms.append('"').append(term.strip()).append("\" ");
            } else {
                terms.append(term.strip()).append(' ');
            }
        }
        return terms.toString();
    }

    private static String finishQuery(String screenName, String terms, java.time.LocalDate since,
                                      java.time.LocalDate until, String filter) {
        // NONE = 不加附加條件(Windows 的環境變數設成空字串等於刪掉它，所以用 NONE 表示)
        String extra = filter == null || filter.isBlank() || "NONE".equalsIgnoreCase(filter.strip())
                ? "" : filter.strip() + " ";
        return "from:" + screenName + " " + terms + extra + "since:" + since + " until:" + until;
    }

    /**
     * 用 X 搜尋抓某帳號「內文含 keyword、有圖片、非轉推」的貼文，限定 [since, until) 日期區間(UTC，until 不含)。
     * 用來補媒體時間線回溯不到的舊貼文：區間切小之後，每一段的結果都遠少於時間線的深度上限。
     * 被限流時回傳已抓到的部分並標記 truncatedByRateLimit。
     */
    public MediaTimelineResult searchTweets(String screenName, String keyword, java.time.LocalDate since,
                                            java.time.LocalDate until, int pageSize, long timeoutSeconds,
                                            String resultsTab) {
        String query = buildSearchQuery(screenName, keyword, since, until, searchFilter, searchQuote);
        String url = "https://x.com/search?q=" + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8);
        return credentialService.withCookieFile(cookieFile -> {
            List<String> cmd = new ArrayList<>(List.of(
                    executable, "--config-ignore",
                    "-o", "ratelimit=abort",
                    "-o", "limit=" + pageSize));
            // X 搜尋有「最新(latest)」「熱門(top)」「媒體(media)」等分頁。gallery-dl 預設用最新，
            // 但實測最新分頁對舊貼文收錄不全(網頁上熱門分頁看得到的貼文，最新分頁搜不到)
            if (resultsTab != null && !resultsTab.isBlank() && !"latest".equalsIgnoreCase(resultsTab)) {
                cmd.add("-o");
                cmd.add("search-results=" + resultsTab.strip().toLowerCase());
            }
            cmd.addAll(List.of("--dump-json", "--cookies", cookieFile.toString(), url));
            ParseResult r = parse(exec(cmd, timeoutSeconds), screenName, true);
            return new MediaTimelineResult(r.tweets, r.rateLimited);
        });
    }

    private String exec(List<String> cmd, long timeoutSeconds) {
        Path stderrFile = null;
        try {
            stderrFile = Files.createTempFile("twh-gdl-err-", ".txt");
            ProcessBuilder pb = new ProcessBuilder(cmd);
            // 讓 gallery-dl 在 Windows 也以 UTF-8 輸出，否則日文內容會變亂碼
            pb.environment().put("PYTHONUTF8", "1");
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            pb.redirectError(stderrFile.toFile());
            Process proc = pb.start();

            // 看門狗：即使 gallery-dl 卡住不輸出也不關閉管線，逾時後強制結束，讀取才不會永遠卡住
            AtomicBoolean timedOut = new AtomicBoolean(false);
            Thread watchdog = new Thread(() -> {
                try {
                    if (!proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                        timedOut.set(true);
                        proc.destroyForcibly();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "gallery-dl-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();

            // stdout 可能很大，必須邊跑邊讀，不然管線塞滿會卡死
            byte[] stdout = proc.getInputStream().readAllBytes();
            proc.waitFor();
            watchdog.interrupt();
            if (timedOut.get()) {
                throw new GalleryDlException("gallery-dl 執行超過 " + timeoutSeconds + " 秒，已中止");
            }
            String out = new String(stdout, StandardCharsets.UTF_8);
            int exit = proc.exitValue();
            String stderr = Files.readString(stderrFile, StandardCharsets.UTF_8);
            lastStderrTail = redact(lastLines(stderr, 6));
            if (stderr.contains("AuthRequired")) {
                throw new AuthRequiredException("X 要求登入或拒絕了目前的憑證");
            }
            if (exit != 0 && out.isBlank()) {
                throw new GalleryDlException("gallery-dl 結束碼 " + exit + ": " + redact(lastLines(stderr, 3)));
            }
            return out;
        } catch (IOException e) {
            throw new GalleryDlException("無法執行 gallery-dl(" + executable + ")，請確認已安裝並在 PATH 中，或設定 "
                    + "twitterhub.gallerydl.executable: " + redact(String.valueOf(e.getMessage())), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GalleryDlException("gallery-dl 執行被中斷", e);
        } finally {
            if (stderrFile != null) {
                try {
                    Files.deleteIfExists(stderrFile);
                } catch (IOException ignored) {
                    // 忽略
                }
            }
        }
    }

    /**
     * 抓某帳號在 [since, until) 這段時間的原創貼文與引用推文(用 X 搜尋，排除轉推與回覆)，含互動數字與引用的原貼文。
     * 時間用 since_time / until_time(Unix 秒)，所以「一天」可以精確到台北時間的 00:00～24:00，不受 UTC 日期限制。
     * 被限流時回傳已抓到的部分並標記 truncatedByRateLimit。
     */
    public MediaTimelineResult searchAccountPosts(String screenName, Instant since, Instant until,
                                                  int pageSize, int maxPosts, long timeoutSeconds) {
        String query = buildAccountQuery(screenName, since, until, feedSearchFilter);
        String url = "https://x.com/search?q=" + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8);
        return credentialService.withCookieFile(cookieFile -> {
            List<String> cmd = new ArrayList<>(List.of(
                    executable, "--config-ignore",
                    "-o", "ratelimit=abort",
                    "-o", "quoted=true",
                    // 純文字貼文也要：gallery-dl 預設只輸出有媒體(圖片/影片)的貼文，
                    // 不加這個，只發文字的帳號(快訊、研究者)會一則都抓不到
                    "-o", "text-tweets=true",
                    "-o", "limit=" + pageSize));
            if (feedSearchResults != null && !feedSearchResults.isBlank() && !"latest".equalsIgnoreCase(feedSearchResults)) {
                cmd.add("-o");
                cmd.add("search-results=" + feedSearchResults.strip().toLowerCase());
            }
            cmd.addAll(List.of(
                    // 單次搜尋最多取幾則：通訊社、快訊類帳號一天可能發上百則，設上限免得一次翻幾十頁
                    "--post-range", "1-" + maxPosts,
                    "--dump-json", "--cookies", cookieFile.toString(), url));
            String out = exec(cmd, timeoutSeconds);
            ParseResult r = parse(out, screenName, true);
            if (r.tweets.isEmpty() && !r.rateLimited) {
                // 搜尋沒有結果時留下線索(輸出長度與開頭、gallery-dl 的訊息；token 已遮蔽)，方便判斷是真的沒貼文還是搜尋出了問題
                log.info("(診斷)@{} 搜尋沒有結果：{}；stdout {} 字元，開頭 {}；stderr {}", screenName, query, out.length(),
                        redact(out.length() > 300 ? out.substring(0, 300) : out), lastStderrTail);
            }
            return new MediaTimelineResult(r.tweets, r.rateLimited);
        });
    }

    static String buildAccountQuery(String screenName, Instant since, Instant until, String filter) {
        String extra = filter == null || filter.isBlank() || "NONE".equalsIgnoreCase(filter.strip())
                ? "" : filter.strip() + " ";
        return "from:" + screenName + " " + extra + "since_time:" + since.getEpochSecond()
                + " until_time:" + until.getEpochSecond();
    }

    /**
     * 解析 gallery-dl --dump-json 的輸出。格式是一個 JSON 陣列，每個元素 [類型, ...]：
     * 2 = 目錄資訊、3 = [3, 檔案網址, metadata]、-1 = [-1, {error: ...}]。
     * 注意 --dump-json 時錯誤是寫在這個陣列裡(結束碼仍是 0)，所以一定要檢查 -1。
     * 同一則貼文有多個媒體時會出現多筆 type 3，依 tweet_id 合併。
     */
    static List<FetchedTweet> parseDump(String json, String screenName) {
        return parse(json, screenName, false).tweets;
    }

    private record ParseResult(List<FetchedTweet> tweets, boolean rateLimited) {
    }

    /** tolerateRateLimit = true 時，遇到限流不丟例外，而是回傳已解析到的部分並標記 rateLimited(完全沒有資料才丟)。 */
    private static ParseResult parse(String json, String screenName, boolean tolerateRateLimit) {
        if (json == null || json.isBlank()) {
            return new ParseResult(List.of(), false);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (IOException e) {
            throw new GalleryDlException("gallery-dl 輸出不是合法 JSON，格式可能已變更", e);
        }
        if (!root.isArray()) {
            throw new GalleryDlException("gallery-dl 輸出格式非預期(不是陣列)");
        }

        Map<String, FetchedTweet> byId = new LinkedHashMap<>();
        String otherError = null;
        boolean rateLimited = false;
        for (JsonNode item : root) {
            if (!item.isArray() || item.isEmpty()) {
                continue;
            }
            int kind = item.get(0).asInt();
            if (kind == 2) {
                // 每則貼文開頭都有一筆目錄資訊(含 tweet_id)；純文字貼文沒有檔案，只會出現這一筆
                JsonNode dir = item.size() > 1 ? item.get(1) : null;
                String id = dir == null ? "" : dir.path("tweet_id").asText("");
                if (!id.isEmpty() && !"0".equals(id) && !byId.containsKey(id)) {
                    byId.put(id, toTweet(dir, id, screenName));
                }
                continue;
            }
            if (kind == -1) {
                JsonNode err = item.size() > 1 ? item.get(1) : null;
                String name = err == null ? "" : err.path("error").asText("");
                if ("AuthRequired".equals(name)) {
                    throw new AuthRequiredException("X 要求登入或拒絕了目前的憑證");
                }
                if (err != null && err.path("message").asText("").contains("Rate limit")) {
                    if (!tolerateRateLimit) {
                        throw new RateLimitedException("X 對登入型抓取限流 (screenName=" + screenName + ")");
                    }
                    rateLimited = true;
                    continue;
                }
                otherError = name.isEmpty() ? "未知錯誤" : name + ": " + (err == null ? "" : err.path("message").asText(""));
                continue;
            }
            if (kind != 3 || item.size() < 3) {
                continue;
            }
            JsonNode meta = item.get(2);
            String tweetId = meta.path("tweet_id").asText("");
            if (tweetId.isEmpty() || "0".equals(tweetId)) {
                continue;
            }
            FetchedTweet ft = byId.get(tweetId);
            if (ft == null) {
                ft = toTweet(meta, tweetId, screenName);
                byId.put(tweetId, ft);
            }
            FetchedMedia fm = toMedia(item.get(1).asText(), meta);
            if (fm != null) {
                ft.media.add(fm);
            }
        }

        if (rateLimited && byId.isEmpty()) {
            throw new RateLimitedException("X 對登入型抓取限流 (screenName=" + screenName + ")");
        }
        if (byId.isEmpty() && otherError != null) {
            String lower = otherError.toLowerCase();
            if (lower.contains("notfound") || lower.contains("suspended") || lower.contains("protected")
                    || lower.contains("unavailable") || lower.contains("not found")) {
                throw new AccountLevelFetchException("帳號不存在、被鎖定或停權: " + otherError);
            }
            throw new GalleryDlException("gallery-dl 回報錯誤: " + otherError);
        }
        return new ParseResult(new ArrayList<>(byId.values()), rateLimited);
    }

    private static FetchedTweet toTweet(JsonNode meta, String tweetId, String screenName) {
        FetchedTweet ft = new FetchedTweet();
        ft.tweetId = tweetId;
        String author = meta.path("author").path("name").asText("");
        ft.authorScreenName = author.isEmpty() ? screenName : author;
        String nick = meta.path("author").path("nick").asText("");
        ft.authorDisplayName = nick.isEmpty() ? null : nick;
        long quoteId = meta.path("quote_id").asLong(0);
        ft.quoteId = quoteId != 0 ? String.valueOf(quoteId) : null;
        String quotedBy = meta.path("quote_by").asText("");
        ft.quotedBy = quotedBy.isEmpty() ? null : quotedBy;
        long retweetId = meta.path("retweet_id").asLong(0);
        ft.retweet = retweetId != 0;
        ft.retweetOfTweetId = ft.retweet ? String.valueOf(retweetId) : null;
        Instant postedAt = parseDate(meta.path("date").asText(""));
        ft.postedAt = postedAt;
        // 轉推時 date_original 是原貼文的時間；一般貼文沒有這個欄位
        ft.originalCreatedAt = meta.hasNonNull("date_original") ? parseDate(meta.get("date_original").asText()) : postedAt;
        String replyTo = meta.path("reply_to").asText("");
        ft.inReplyToScreenName = replyTo.isEmpty() ? null : replyTo;
        ft.text = meta.path("content").asText("");
        ft.permalink = "https://x.com/" + ft.authorScreenName + "/status/" + tweetId;
        ft.likeCount = count(meta, "favorite_count");
        ft.retweetCount = count(meta, "retweet_count");
        ft.replyCount = count(meta, "reply_count");
        ft.quoteCount = count(meta, "quote_count");
        ft.viewCount = count(meta, "view_count");
        ft.bookmarkCount = count(meta, "bookmark_count");
        String avatar = meta.path("user").path("profile_image").asText("");
        // 時間軸擁有者的頭像放大版(把 _normal 換成 _400x400)
        ft.timelineOwnerAvatarUrl = avatar.isEmpty() ? null : avatar.replace("_normal.", "_400x400.");
        return ft;
    }

    private static Long count(JsonNode meta, String field) {
        JsonNode v = meta.path(field);
        return v.isNumber() ? v.asLong() : null;
    }

    private static FetchedMedia toMedia(String url, JsonNode meta) {
        MediaType type = switch (meta.path("type").asText("")) {
            case "photo" -> MediaType.PHOTO;
            case "video" -> MediaType.VIDEO;
            case "animated_gif" -> MediaType.ANIMATED_GIF;
            default -> null;
        };
        if (type == null || url == null || !url.startsWith("http")) {
            return null;
        }
        FetchedMedia fm = new FetchedMedia();
        fm.type = type;
        fm.sourceUrl = url;
        fm.width = meta.hasNonNull("width") ? meta.get("width").asInt() : null;
        fm.height = meta.hasNonNull("height") ? meta.get("height").asInt() : null;
        return fm;
    }

    private static Instant parseDate(String s) {
        try {
            return LocalDateTime.parse(s, GDL_DATE).toInstant(ZoneOffset.UTC);
        } catch (Exception e) {
            // 日期解析不了時退而求其次用現在，避免整則貼文丟失；排序會稍有偏差但資料不遺失
            log.warn("無法解析 gallery-dl 日期 '{}'，改用現在時間", s);
            return Instant.now();
        }
    }

    private String redact(String text) {
        String token = credentialService.peekTokenForRedaction();
        String result = text == null ? "" : text;
        if (token != null && !token.isEmpty()) {
            result = result.replace(token, "***");
        }
        return result;
    }

    private static String lastLines(String text, int n) {
        String[] lines = text.strip().split("\\R");
        int from = Math.max(0, lines.length - n);
        return String.join(" | ", java.util.Arrays.copyOfRange(lines, from, lines.length));
    }
}
