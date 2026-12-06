package com.twitterhub.service;

import com.twitterhub.entity.DictEntry;
import com.twitterhub.entity.DictForm;
import com.twitterhub.repository.DictEntryRepository;
import com.twitterhub.repository.DictFormRepository;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DictTest {

    private static DictEntry entry(String word, String translation, String exchange) {
        DictEntry e = new DictEntry();
        e.setWord(word);
        e.setPhonetic("ˈfoʊn");
        e.setTranslation(translation);
        e.setExchange(exchange);
        e.setTag("gk cet4");
        return e;
    }

    @Test
    void 整理單字_小寫_去標點_去所有格() {
        assertEquals("model", DictService.normalize("Model,"));
        assertEquals("openai", DictService.normalize("OpenAI's"));
        assertEquals("don't", DictService.normalize("don't"));
        assertEquals("", DictService.normalize("2026"));
    }

    @Test
    void 解析詞形變化() {
        List<DictService.Form> forms = DictService.parseExchange("p:ran/d:run/i:running/3:runs/0:run/1:pd");
        assertEquals(List.of(new DictService.Form("過去式", "ran"), new DictService.Form("過去分詞", "run"),
                new DictService.Form("現在分詞", "running"), new DictService.Form("第三人稱單數", "runs")), forms);
        assertTrue(DictService.parseExchange(null).isEmpty());
    }

    @Test
    void 釋義拆成一行一個_兩個字元的反斜線n也要拆() {
        assertEquals(List.of("n. 模型", "v. 做模特兒"), DictService.splitTranslation("n. 模型\\nv. 做模特兒"));
    }

    @Test
    void 查字_直接命中_變化形還原_備援字尾規則() {
        DictEntryRepository entries = mock(DictEntryRepository.class);
        DictFormRepository forms = mock(DictFormRepository.class);
        when(entries.findById("run")).thenReturn(Optional.of(entry("run", "v. 跑", "i:running")));
        when(entries.findById("model")).thenReturn(Optional.of(entry("model", "n. 模型", null)));
        DictForm f = new DictForm();
        f.setForm("running");
        f.setLemma("run");
        when(forms.findById("running")).thenReturn(Optional.of(f));
        when(entries.findById("running")).thenReturn(Optional.empty());
        when(entries.findById("models")).thenReturn(Optional.empty());
        when(forms.findById("models")).thenReturn(Optional.empty());
        when(forms.findById("model")).thenReturn(Optional.empty());
        DictService service = new DictService(entries, forms);

        DictService.Result direct = service.lookup("Model").orElseThrow();
        assertEquals("model", direct.word());
        assertNull(direct.lemma());

        DictService.Result inflected = service.lookup("running").orElseThrow();
        assertEquals("run", inflected.lemma());

        DictService.Result stem = service.lookup("models").orElseThrow();   // 字典沒收 models，靠字尾規則找到 model
        assertEquals("model", stem.lemma());

        assertTrue(service.lookup("zzzz").isEmpty());
        assertTrue(service.lookup("2026").isEmpty());
    }

    @Test
    void 簡體釋義轉成繁體() {
        assertEquals("n. 罩；風帽；學位連領帽", DictImportService.toTraditional("n. 罩；风帽；学位连领帽"));
        assertEquals("[網絡] 胡德", DictImportService.toTraditional("[网络] 胡德").replace("[網路]", "[網絡]"));
        assertEquals("abc 123", DictImportService.toTraditional("abc 123"));
    }

    @Test
    void 術語表一行的格式() {
        assertArrayEquals(new String[]{"agent", "ˈeɪdʒənt", "代理"}, DictImportService.parseGlossaryLine("Agent|ˈeɪdʒənt|代理"));
        assertArrayEquals(new String[]{"llm", null, "大型語言模型"}, DictImportService.parseGlossaryLine("llm||大型語言模型"));
        assertNull(DictImportService.parseGlossaryLine("# 註解"));
        assertNull(DictImportService.parseGlossaryLine("壞的一行"));
    }

    @Test
    void CSV讀取_引號內的逗號與換行與雙引號() throws IOException {
        String csv = "word,translation\nhello,\"你好,哈囉\"\r\nquote,\"他說\"\"嗨\"\"\n第二行\"\nlast,x";
        DictImportService.CsvReader r = new DictImportService.CsvReader(new StringReader(csv));
        assertEquals(List.of("word", "translation"), r.readRecord());
        assertEquals(List.of("hello", "你好,哈囉"), r.readRecord());
        assertEquals(List.of("quote", "他說\"嗨\"\n第二行"), r.readRecord());
        assertEquals(List.of("last", "x"), r.readRecord());
        assertNull(r.readRecord());
    }
}
