package com.twitterhub.service;

import com.twitterhub.entity.DictEntry;
import com.twitterhub.entity.DictForm;
import com.twitterhub.repository.DictEntryRepository;
import com.twitterhub.repository.DictFormRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 離線英中查字：先查自己維護的術語，再查字典；查不到時還原詞形(running → run)再查。 */
@Service
public class DictService {

    public record Form(String label, String word) {
    }

    public record Result(String word, String lemma, String phonetic, List<String> translations,
                         List<Form> forms, List<String> levels, boolean glossary) {
    }

    private static final Pattern WORD_CLEAN = Pattern.compile("^[^a-z]+|[^a-z]+$");
    private static final Pattern POSSESSIVE = Pattern.compile("['’]s$");

    /** ECDICT exchange 欄位的代號 → 中文說明 */
    private static final Map<String, String> FORM_LABELS = Map.of(
            "p", "過去式", "d", "過去分詞", "i", "現在分詞", "3", "第三人稱單數",
            "r", "比較級", "t", "最高級", "s", "複數");

    private static final Map<String, String> LEVEL_LABELS = Map.of(
            "zk", "中考", "gk", "高考", "cet4", "四級", "cet6", "六級", "ky", "考研",
            "toefl", "托福", "ielts", "雅思", "gre", "GRE");

    private final DictEntryRepository entryRepository;
    private final DictFormRepository formRepository;

    public DictService(DictEntryRepository entryRepository, DictFormRepository formRepository) {
        this.entryRepository = entryRepository;
        this.formRepository = formRepository;
    }

    /** 整理成查字用的單字：小寫、去掉頭尾的標點與數字、去掉 's 所有格。 */
    static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String w = raw.strip().toLowerCase(Locale.ROOT);
        w = POSSESSIVE.matcher(w).replaceFirst("");
        return WORD_CLEAN.matcher(w).replaceAll("");
    }

    /** 解析 "p:ran/d:run/i:running/3:runs/0:run/1:pd" 成「過去式 ran」這樣的清單；不認得的代號略過。 */
    static List<Form> parseExchange(String exchange) {
        List<Form> out = new ArrayList<>();
        if (exchange == null || exchange.isBlank()) {
            return out;
        }
        for (String part : exchange.split("/")) {
            int colon = part.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String label = FORM_LABELS.get(part.substring(0, colon));
            String word = part.substring(colon + 1).strip();
            if (label != null && !word.isEmpty()) {
                out.add(new Form(label, word));
            }
        }
        return out;
    }

    static List<String> parseLevels(String tag) {
        List<String> out = new ArrayList<>();
        if (tag != null) {
            for (String t : tag.split("\\s+")) {
                String label = LEVEL_LABELS.get(t);
                if (label != null) {
                    out.add(label);
                }
            }
        }
        return out;
    }

    /** 釋義拆成一行一個；ECDICT 檔案裡換行是兩個字元的 \n。 */
    static List<String> splitTranslation(String translation) {
        List<String> out = new ArrayList<>();
        if (translation == null) {
            return out;
        }
        for (String line : translation.replace("\\n", "\n").split("\\R")) {
            String s = line.strip();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    public Optional<Result> lookup(String raw) {
        String w = normalize(raw);
        if (w.isEmpty() || w.length() > 60) {
            return Optional.empty();
        }
        Optional<DictEntry> entry = find(w);
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        DictEntry e = entry.get();
        List<String> translations = splitTranslation(e.getTranslation());
        if (translations.isEmpty()) {
            return Optional.empty();
        }
        String lemma = e.getWord().equals(w) ? null : e.getWord();
        return Optional.of(new Result(w, lemma, e.getPhonetic(), translations, parseExchange(e.getExchange()),
                parseLevels(e.getTag()), e.isGlossary()));
    }

    private Optional<DictEntry> find(String w) {
        Optional<DictEntry> direct = entryRepository.findById(w);
        if (direct.isPresent()) {
            return direct;
        }
        Optional<DictForm> form = formRepository.findById(w);
        if (form.isPresent()) {
            Optional<DictEntry> lemma = entryRepository.findById(form.get().getLemma());
            if (lemma.isPresent()) {
                return lemma;
            }
        }
        for (String candidate : stemCandidates(w)) {
            Optional<DictEntry> e = entryRepository.findById(candidate);
            if (e.isPresent()) {
                return e;
            }
        }
        return Optional.empty();
    }

    /** 字典沒有收這個變化形時的備援：用常見的字尾規則猜原形(只在查不到時用)。 */
    static Set<String> stemCandidates(String w) {
        Set<String> out = new LinkedHashSet<>();
        if (w.endsWith("ies") && w.length() > 4) {
            out.add(w.substring(0, w.length() - 3) + "y");
        }
        if (w.endsWith("es") && w.length() > 3) {
            out.add(w.substring(0, w.length() - 2));
        }
        if (w.endsWith("s") && w.length() > 3) {
            out.add(w.substring(0, w.length() - 1));
        }
        if (w.endsWith("ed") && w.length() > 4) {
            String base = w.substring(0, w.length() - 2);
            out.add(base);
            out.add(base + "e");
            if (base.length() > 2 && base.charAt(base.length() - 1) == base.charAt(base.length() - 2)) {
                out.add(base.substring(0, base.length() - 1));
            }
        }
        if (w.endsWith("ing") && w.length() > 5) {
            String base = w.substring(0, w.length() - 3);
            out.add(base);
            out.add(base + "e");
            if (base.length() > 2 && base.charAt(base.length() - 1) == base.charAt(base.length() - 2)) {
                out.add(base.substring(0, base.length() - 1));
            }
        }
        if (w.endsWith("ly") && w.length() > 4) {
            out.add(w.substring(0, w.length() - 2));
        }
        out.remove(w);
        return out;
    }
}
