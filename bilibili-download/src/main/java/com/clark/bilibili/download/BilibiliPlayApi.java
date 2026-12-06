package com.clark.bilibili.download;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.WbiKeyProvider;
import com.clark.bilibili.api.WbiSigner;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.PlayInfo.Page;
import com.clark.bilibili.download.PlayInfo.Stream;
import com.clark.bilibili.download.PlayInfo.Streams;
import com.clark.bilibili.download.PlayInfo.VideoInfo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 直接呼叫 B站的影片資訊與播放位址 API，完全不碰影片網頁。
 * <p>
 * 這是 yt-dlp 失效時的備援路徑。yt-dlp 要先解析影片網頁裡的初始資料，而 B站目前對它回的是
 * 沒填內容的空模板；API 這條路不經過網頁，所以不受影響。
 * <p>
 * 2026-10-25 實測（不登入、只帶 buvid）：
 * <ul>
 *   <li>{@code /x/web-interface/wbi/view}（要 WBI 簽名）可取得 cid 與分P</li>
 *   <li>{@code /x/player/wbi/playurl}（新端點）未登入只給 480P</li>
 *   <li>{@code /x/player/playurl} 加 {@code try_look=1}（舊端點，不需簽名）未登入可拿到 1080P</li>
 * </ul>
 * 因此取播放位址刻意用舊端點。若 {@code monitor.api.cookie} 設了登入的 SESSDATA，
 * 請求會自動帶上，B站會依帳號權限給出更高畫質，不需要另外的設定。
 * <p>
 * 這個端點是 B站隨時可能調整的非公開行為，備援也可能哪天失效 —— 失效時的訊息會
 * 一併帶進放棄下載的告警，不會悄悄失敗。
 */
@Component
public class BilibiliPlayApi {

    private static final String VIEW_PATH = "/x/web-interface/wbi/view";
    private static final String PLAYURL_PATH = "/x/player/playurl";

    private static final String VIDEO_PAGE = "https://www.bilibili.com/video/%s/";
    private static final String ORIGIN = "https://www.bilibili.com";

    private final RestClient restClient;
    private final WbiKeyProvider wbiKeyProvider;
    private final ObjectMapper objectMapper;
    private final String baseUrl;

    public BilibiliPlayApi(RestClient bilibiliRestClient,
                           WbiKeyProvider wbiKeyProvider,
                           ObjectMapper objectMapper,
                           MonitorProperties properties) {
        this.restClient = bilibiliRestClient;
        this.wbiKeyProvider = wbiKeyProvider;
        this.objectMapper = objectMapper;
        this.baseUrl = properties.api().baseUrl();
    }

    /** 標題與分P 清單。 */
    public VideoInfo fetchVideoInfo(String bvid) throws IOException {
        String query;
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("bvid", bvid);
            query = WbiSigner.sign(params, wbiKeyProvider.mixinKey(), Instant.now().getEpochSecond());
        } catch (RuntimeException e) {
            wbiKeyProvider.invalidate();
            throw new IOException("取得 WBI 簽名失敗：" + e.getMessage(), e);
        }

        JsonNode data = getData(VIEW_PATH + "?" + query, bvid);

        List<Page> pages = new ArrayList<>();
        for (JsonNode page : data.path("pages")) {
            pages.add(new Page(page.path("cid").asLong(), page.path("page").asInt(pages.size() + 1),
                    page.path("part").asText("")));
        }
        if (pages.isEmpty()) {
            // 單P 影片理論上也會有一筆 pages；萬一沒有，用頂層 cid 補上，不讓整部影片因此下載不了
            long cid = data.path("cid").asLong();
            if (cid == 0) {
                throw new IOException("影片資訊裡沒有 cid，無法取得播放位址");
            }
            pages.add(new Page(cid, 1, ""));
        }
        JsonNode owner = data.path("owner");
        long pubdate = data.path("pubdate").asLong();
        return new VideoInfo(data.path("title").asText(""), pages,
                owner.has("mid") ? owner.path("mid").asText() : null,
                owner.path("name").asText(null),
                pubdate > 0 ? Instant.ofEpochSecond(pubdate) : null);
    }

    /** 指定分P 的所有 DASH 影音流。 */
    public Streams fetchStreams(String bvid, long cid) throws IOException {
        // qn=127 / fnval=4048 / fourk=1：要求 DASH 且盡可能高畫質，實際給多少由 B站依身分決定
        String query = "bvid=" + bvid + "&cid=" + cid + "&qn=127&fnval=4048&fourk=1&try_look=1";
        JsonNode dash = getData(PLAYURL_PATH + "?" + query, bvid).path("dash");
        if (dash.isMissingNode() || dash.isNull()) {
            throw new IOException("播放位址回應裡沒有 DASH 影音流");
        }

        List<Stream> video = parseStreams(dash.path("video"));
        List<Stream> audio = parseStreams(dash.path("audio"));
        if (video.isEmpty() || audio.isEmpty()) {
            throw new IOException("DASH 影音流不完整（影片 %d 條、音訊 %d 條）".formatted(video.size(), audio.size()));
        }
        return new Streams(video, audio);
    }

    private JsonNode getData(String pathAndQuery, String bvid) throws IOException {
        String body;
        try {
            body = restClient.get()
                    .uri(URI.create(baseUrl + pathAndQuery))
                    // 真實情境是使用者正停在這部影片的頁面
                    .header("Referer", VIDEO_PAGE.formatted(bvid))
                    .header("Origin", ORIGIN)
                    .retrieve()
                    // 狀態碼交給下面統一判讀，不讓任何狀態碼拋例外
                    .onStatus(status -> true, (request, response) -> {
                    })
                    .body(String.class);
        } catch (RuntimeException e) {
            throw new IOException("連線失敗：" + e.getMessage(), e);
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(body == null ? "" : body);
        } catch (IOException e) {
            throw new IOException("回應不是 JSON（可能被導到驗證頁）：" + abbreviate(body), e);
        }
        if (root == null || root.isMissingNode() || !root.has("code")) {
            throw new IOException("回應結構不符預期：" + abbreviate(body));
        }
        int code = root.path("code").asInt();
        if (code != 0) {
            throw new IOException("業務碼 %d：%s".formatted(code, root.path("message").asText("")));
        }
        return root.path("data");
    }

    private static List<Stream> parseStreams(JsonNode nodes) {
        List<Stream> streams = new ArrayList<>();
        for (JsonNode node : nodes) {
            List<String> urls = new ArrayList<>();
            addUrl(urls, node.path("baseUrl").asText(node.path("base_url").asText("")));
            JsonNode backups = node.has("backupUrl") ? node.path("backupUrl") : node.path("backup_url");
            for (JsonNode backup : backups) {
                addUrl(urls, backup.asText(""));
            }
            if (urls.isEmpty()) {
                continue;
            }
            streams.add(new Stream(node.path("id").asInt(), node.path("codecs").asText(""),
                    node.path("width").asInt(), node.path("height").asInt(),
                    node.path("bandwidth").asLong(), List.copyOf(urls)));
        }
        return streams;
    }

    private static void addUrl(List<String> urls, String url) {
        if (!url.isBlank() && !urls.contains(url)) {
            urls.add(url);
        }
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "（空）";
        }
        String flat = body.replaceAll("\\s+", " ").strip();
        return flat.length() > 120 ? flat.substring(0, 120) + "…" : flat;
    }
}
