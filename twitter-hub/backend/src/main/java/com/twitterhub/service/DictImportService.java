package com.twitterhub.service;

import com.twitterhub.repository.DictEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 啟動時匯入離線字典：
 * 1. 自己維護的 AI 術語表(resources/ai-glossary.txt)：每次啟動都更新到資料庫，改了檔案重啟就生效。
 * 2. ECDICT 的 CSV(預設放在 backend/data/ecdict.csv，這個檔案很大，不進版控)：資料庫裡還沒有字典資料時才匯入，
 *    在背景執行，不拖慢啟動。檔案不存在就略過，頁面上只是查不到一般單字，術語表仍可用。
 *
 * ECDICT：https://github.com/skywind3000/ECDICT (MIT 授權)。只保留單一單字、有中文釋義、且有詞頻或考試標籤的，
 * 排除詞組與冷僻字，資料庫才不會被塞進幾十萬筆用不到的資料。
 */
@Component
public class DictImportService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DictImportService.class);
    private static final Pattern SINGLE_WORD = Pattern.compile("^[A-Za-z][A-Za-z'-]*$");
    private static final int BATCH = 2000;

    private final JdbcTemplate jdbc;
    private final DictEntryRepository entryRepository;

    @Value("${twitterhub.dict.csv-path:data/ecdict.csv}")
    private String csvPath;

    public DictImportService(JdbcTemplate jdbc, DictEntryRepository entryRepository) {
        this.jdbc = jdbc;
        this.entryRepository = entryRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        loadGlossary();
        Path csv = Path.of(csvPath);
        if (entryRepository.countByGlossaryFalse() > 0) {
            return;
        }
        if (!Files.isRegularFile(csv)) {
            log.info("沒有字典資料檔 {}，只有 AI 術語表可用(要一般英中字典請放入 ECDICT 的 ecdict.csv)", csv.toAbsolutePath());
            return;
        }
        Thread t = new Thread(() -> importEcdict(csv), "dict-import");
        t.setDaemon(true);
        t.start();
    }

    void loadGlossary() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new ClassPathResource("ai-glossary.txt").getInputStream(), StandardCharsets.UTF_8))) {
            int n = 0;
            String line;
            while ((line = r.readLine()) != null) {
                String[] g = parseGlossaryLine(line);
                if (g == null) {
                    continue;
                }
                jdbc.update("MERGE INTO dict_entry (word, phonetic, translation, exchange, tag, glossary) "
                        + "KEY (word) VALUES (?, ?, ?, NULL, NULL, TRUE)", g[0], g[1], g[2]);
                n++;
            }
            log.info("AI 術語表已載入 {} 筆", n);
        } catch (IOException e) {
            log.warn("讀取 AI 術語表失敗: {}", e.getMessage());
        }
    }

    /** @return [術語(小寫), 音標或 null, 中文]；註解、空行、格式錯誤回傳 null */
    static String[] parseGlossaryLine(String line) {
        String s = line.strip();
        if (s.isEmpty() || s.startsWith("#")) {
            return null;
        }
        String[] p = s.split("\\|", 3);
        if (p.length < 3 || p[0].isBlank() || p[2].isBlank()) {
            return null;
        }
        return new String[]{p[0].strip().toLowerCase(Locale.ROOT), p[1].isBlank() ? null : p[1].strip(), p[2].strip()};
    }

    private void importEcdict(Path csv) {
        long start = System.currentTimeMillis();
        log.info("開始匯入字典 {}", csv.toAbsolutePath());
        int rows = 0;
        int kept = 0;
        List<Object[]> entries = new ArrayList<>();
        List<Object[]> forms = new ArrayList<>();
        try (Reader reader = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            CsvReader csvReader = new CsvReader(reader);
            List<String> header = csvReader.readRecord();
            if (header == null) {
                return;
            }
            int iWord = header.indexOf("word"), iPhonetic = header.indexOf("phonetic"),
                    iTranslation = header.indexOf("translation"), iCollins = header.indexOf("collins"),
                    iOxford = header.indexOf("oxford"), iTag = header.indexOf("tag"), iBnc = header.indexOf("bnc"),
                    iFrq = header.indexOf("frq"), iExchange = header.indexOf("exchange");
            if (iWord < 0 || iTranslation < 0) {
                log.warn("字典檔欄位不符(找不到 word / translation)，略過匯入");
                return;
            }
            List<String> rec;
            while ((rec = csvReader.readRecord()) != null) {
                rows++;
                String word = get(rec, iWord);
                String translation = get(rec, iTranslation);
                if (!SINGLE_WORD.matcher(word).matches() || translation.isBlank()) {
                    continue;
                }
                boolean common = positive(get(rec, iFrq)) || positive(get(rec, iBnc)) || positive(get(rec, iCollins))
                        || positive(get(rec, iOxford)) || !get(rec, iTag).isBlank();
                if (!common) {
                    continue;
                }
                String lemma = word.toLowerCase(Locale.ROOT);
                String exchange = get(rec, iExchange);
                entries.add(new Object[]{lemma, nullIfBlank(get(rec, iPhonetic)), clip(toTraditional(translation), 4000),
                        nullIfBlank(clip(exchange, 500)), nullIfBlank(clip(get(rec, iTag), 200))});
                for (DictService.Form f : DictService.parseExchange(exchange)) {
                    String form = f.word().toLowerCase(Locale.ROOT);
                    if (!form.equals(lemma) && SINGLE_WORD.matcher(form).matches()) {
                        forms.add(new Object[]{form, lemma});
                    }
                }
                kept++;
                if (entries.size() >= BATCH) {
                    flush(entries, forms);
                }
            }
            flush(entries, forms);
        } catch (IOException | RuntimeException e) {
            log.error("匯入字典失敗(已匯入的部分會保留，下次啟動會從頭重匯)", e);
            return;
        }
        log.info("字典匯入完成：讀了 {} 列，保留 {} 個單字，耗時 {} 秒", rows, kept,
                (System.currentTimeMillis() - start) / 1000);
    }

    private void flush(List<Object[]> entries, List<Object[]> forms) {
        if (!entries.isEmpty()) {
            jdbc.batchUpdate("MERGE INTO dict_entry (word, phonetic, translation, exchange, tag, glossary) "
                    + "KEY (word) VALUES (?, ?, ?, ?, ?, FALSE)", entries);
            entries.clear();
        }
        if (!forms.isEmpty()) {
            jdbc.batchUpdate("MERGE INTO dict_form (form, lemma) KEY (form) VALUES (?, ?)", forms);
            forms.clear();
        }
    }

    /** ECDICT 的中文釋義是簡體，轉成繁體再存(字對字轉換，用詞仍可能是大陸用語)。 */
    static String toTraditional(String s) {
        return ChineseConverter.toTraditional(s);
    }

    private static String get(List<String> rec, int i) {
        return i >= 0 && i < rec.size() && rec.get(i) != null ? rec.get(i).strip() : "";
    }

    private static boolean positive(String s) {
        try {
            return !s.isEmpty() && Integer.parseInt(s) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** 最小的 CSV 讀取器：雙引號包起來的欄位可含逗號、換行，"" 代表一個引號。 */
    static class CsvReader {
        private final Reader in;
        private int pushback = -2;

        CsvReader(Reader in) {
            this.in = in instanceof BufferedReader ? in : new BufferedReader(in);
        }

        private int read() throws IOException {
            if (pushback != -2) {
                int c = pushback;
                pushback = -2;
                return c;
            }
            return in.read();
        }

        /** @return 下一筆記錄的各欄位；檔案結束回傳 null */
        List<String> readRecord() throws IOException {
            int c = read();
            if (c == -1) {
                return null;
            }
            if (c == '﻿') {   // 檔案開頭的 BOM
                c = read();
            }
            List<String> fields = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean quoted = false;
            while (true) {
                if (c == -1) {
                    fields.add(cur.toString());
                    return fields;
                }
                if (quoted) {
                    if (c == '"') {
                        int next = read();
                        if (next == '"') {
                            cur.append('"');
                        } else {
                            quoted = false;
                            pushback = next;
                        }
                    } else {
                        cur.append((char) c);
                    }
                } else if (c == '"') {
                    quoted = true;
                } else if (c == ',') {
                    fields.add(cur.toString());
                    cur.setLength(0);
                } else if (c == '\n') {
                    fields.add(cur.toString());
                    return fields;
                } else if (c != '\r') {
                    cur.append((char) c);
                }
                c = read();
            }
        }
    }
}
