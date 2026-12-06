package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.WbiKeyProvider;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.PlayInfo.Streams;
import com.clark.bilibili.download.PlayInfo.VideoInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

class BilibiliPlayApiTest {

    private HttpServer server;
    private BilibiliPlayApi api;

    private volatile String viewBody;
    private volatile String playurlBody;
    private final AtomicReference<String> viewQuery = new AtomicReference<>();
    private final AtomicReference<String> viewReferer = new AtomicReference<>();
    private final AtomicReference<String> playurlPath = new AtomicReference<>();
    private final AtomicReference<String> playurlQuery = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/x/web-interface/wbi/view", exchange -> {
            viewQuery.set(exchange.getRequestURI().getRawQuery());
            viewReferer.set(exchange.getRequestHeaders().getFirst("Referer"));
            respond(exchange, viewBody);
        });
        server.createContext("/x/player/", exchange -> {
            playurlPath.set(exchange.getRequestURI().getPath());
            playurlQuery.set(exchange.getRequestURI().getRawQuery());
            respond(exchange, playurlBody);
        });
        server.start();

        WbiKeyProvider wbiKeyProvider = mock(WbiKeyProvider.class);
        when(wbiKeyProvider.mixinKey()).thenReturn("0123456789abcdef0123456789abcdef");

        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("http://127.0.0.1:" + server.getAddress().getPort(), "ua", "ref", "",
                        Duration.ofSeconds(10)),
                null, null, null, null, null);
        api = new BilibiliPlayApi(RestClient.builder().build(), wbiKeyProvider, new ObjectMapper(), properties);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static final String PLAYURL = """
            {"code":0,"data":{"dash":{
              "video":[
                {"id":80,"baseUrl":"http://cdn/v80","backupUrl":["http://cdn/v80b","http://cdn/v80"],
                 "bandwidth":4000000,"codecs":"avc1.640032","width":1920,"height":1080},
                {"id":32,"base_url":"http://cdn/v32","bandwidth":800000,"codecs":"avc1.64001F","width":852,"height":480}],
              "audio":[{"id":30280,"baseUrl":"http://cdn/a","bandwidth":205118,"codecs":"mp4a.40.2"}]}}}
            """;

    @Test
    void parsesTitleAndPages() throws IOException {
        viewBody = """
                {"code":0,"data":{"title":"範例標題","cid":111,"pages":[
                  {"cid":111,"page":1,"part":"第一章"},{"cid":222,"page":2,"part":"第二章"}]}}""";

        VideoInfo info = api.fetchVideoInfo("BV1abc");

        assertThat(info.title()).isEqualTo("範例標題");
        assertThat(info.pages()).extracting(PlayInfo.Page::cid).containsExactly(111L, 222L);
        assertThat(info.pages()).extracting(PlayInfo.Page::part).containsExactly("第一章", "第二章");
    }

    /** 手動下載用 UP 主 mid 對照追蹤名單、用投稿時間決定檔名前綴。 */
    @Test
    void parsesTheOwnerAndPublishTime() throws IOException {
        viewBody = """
                {"code":0,"data":{"title":"t","pubdate":1792899804,"owner":{"mid":1436313823,"name":"蝶に螢"},
                 "pages":[{"cid":1,"page":1,"part":""}]}}""";

        VideoInfo info = api.fetchVideoInfo("BV1abc");

        assertThat(info.ownerMid()).isEqualTo("1436313823");
        assertThat(info.ownerName()).isEqualTo("蝶に螢");
        assertThat(info.publishedAt()).isEqualTo(java.time.Instant.ofEpochSecond(1792899804L));
    }

    @Test
    void leavesTheOwnerAndPublishTimeEmptyWhenTheResponseHasNone() throws IOException {
        viewBody = "{\"code\":0,\"data\":{\"title\":\"t\",\"pages\":[{\"cid\":1,\"page\":1,\"part\":\"\"}]}}";

        VideoInfo info = api.fetchVideoInfo("BV1abc");

        assertThat(info.ownerMid()).isNull();
        assertThat(info.ownerName()).isNull();
        assertThat(info.publishedAt()).isNull();
    }

    /** 單P 影片理論上也有 pages；沒有時用頂層 cid 補上，不讓整部影片因此下載不了。 */
    @Test
    void fallsBackToTopLevelCidWhenPagesAreMissing() throws IOException {
        viewBody = "{\"code\":0,\"data\":{\"title\":\"單P\",\"cid\":999}}";

        VideoInfo info = api.fetchVideoInfo("BV1abc");

        assertThat(info.pages()).hasSize(1);
        assertThat(info.pages().get(0).cid()).isEqualTo(999L);
    }

    @Test
    void failsWhenThereIsNoCidAtAll() {
        viewBody = "{\"code\":0,\"data\":{\"title\":\"沒有 cid\"}}";

        assertThatThrownBy(() -> api.fetchVideoInfo("BV1abc"))
                .isInstanceOf(IOException.class).hasMessageContaining("cid");
    }

    /** view 端點要 WBI 簽名，少了 wts 與 w_rid 會被拒絕。 */
    @Test
    void signsTheVideoInfoRequestAndSendsTheVideoPageAsReferer() throws IOException {
        viewBody = "{\"code\":0,\"data\":{\"title\":\"t\",\"cid\":1,\"pages\":[{\"cid\":1,\"page\":1,\"part\":\"\"}]}}";

        api.fetchVideoInfo("BV1abc");

        assertThat(viewQuery.get()).contains("bvid=BV1abc").contains("wts=").contains("w_rid=");
        assertThat(viewReferer.get()).isEqualTo("https://www.bilibili.com/video/BV1abc/");
    }

    /**
     * 刻意用舊端點加 try_look=1：2026-10-25 實測未登入時新的 wbi 端點只給 480P，
     * 這個組合才拿得到 1080P。若有人把它「改回新的」，這個測試要擋下來。
     */
    @Test
    void requestsStreamsFromTheLegacyEndpointWithTryLook() throws IOException {
        playurlBody = PLAYURL;

        api.fetchStreams("BV1abc", 4242L);

        assertThat(playurlPath.get()).isEqualTo("/x/player/playurl");
        assertThat(playurlQuery.get())
                .contains("bvid=BV1abc").contains("cid=4242")
                .contains("qn=127").contains("fnval=4048").contains("fourk=1").contains("try_look=1");
    }

    @Test
    void parsesStreamsIncludingBackupUrlsAndSnakeCaseKeys() throws IOException {
        playurlBody = PLAYURL;

        Streams streams = api.fetchStreams("BV1abc", 1L);

        PlayInfo.Stream best = streams.bestVideo();
        assertThat(best.id()).isEqualTo(80);
        assertThat(best.height()).isEqualTo(1080);
        // 主網址在前，備用網址在後，且重複的網址只留一個
        assertThat(best.urls()).containsExactly("http://cdn/v80", "http://cdn/v80b");
        // base_url 這種蛇形命名也要認得
        assertThat(streams.video()).anySatisfy(s -> assertThat(s.urls()).containsExactly("http://cdn/v32"));
        assertThat(streams.bestAudio().id()).isEqualTo(30280);
    }

    @Test
    void businessErrorBecomesAnIoExceptionWithCodeAndMessage() {
        viewBody = "{\"code\":-404,\"message\":\"啥都木有\"}";

        assertThatThrownBy(() -> api.fetchVideoInfo("BV1abc"))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("-404").hasMessageContaining("啥都木有");
    }

    @Test
    void htmlResponseIsReportedAsNotJson() {
        viewBody = "<html><body>請完成驗證</body></html>";

        assertThatThrownBy(() -> api.fetchVideoInfo("BV1abc"))
                .isInstanceOf(IOException.class).hasMessageContaining("不是 JSON");
    }

    @Test
    void missingDashIsReported() {
        playurlBody = "{\"code\":0,\"data\":{\"durl\":[]}}";

        assertThatThrownBy(() -> api.fetchStreams("BV1abc", 1L))
                .isInstanceOf(IOException.class).hasMessageContaining("DASH");
    }

    @Test
    void incompleteDashIsReported() {
        playurlBody = "{\"code\":0,\"data\":{\"dash\":{\"video\":[],\"audio\":[]}}}";

        assertThatThrownBy(() -> api.fetchStreams("BV1abc", 1L))
                .isInstanceOf(IOException.class).hasMessageContaining("不完整");
    }
}
