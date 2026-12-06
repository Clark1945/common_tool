package com.twitterhub.controller;

import com.twitterhub.repository.DictEntryRepository;
import com.twitterhub.service.DictService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 離線英中查字。需要登入(SecurityConfig 預設規則)。 */
@RestController
public class DictController {

    /** found = false 時其餘欄位為空；查不到用 200 回應，免得瀏覽器 console 一直出現紅字。 */
    public record LookupResponse(boolean found, String word, String lemma, String phonetic,
                                 List<String> translations, List<DictService.Form> forms,
                                 List<String> levels, boolean glossary) {
    }

    public record StatusResponse(long entries) {
    }

    private final DictService dictService;
    private final DictEntryRepository entryRepository;

    public DictController(DictService dictService, DictEntryRepository entryRepository) {
        this.dictService = dictService;
        this.entryRepository = entryRepository;
    }

    @GetMapping("/api/dict/{word}")
    public LookupResponse lookup(@PathVariable String word) {
        return dictService.lookup(word)
                .map(r -> new LookupResponse(true, r.word(), r.lemma(), r.phonetic(), r.translations(),
                        r.forms(), r.levels(), r.glossary()))
                .orElseGet(() -> new LookupResponse(false, word, null, null, List.of(), List.of(), List.of(), false));
    }

    /** 字典裡有多少字(不含自己維護的術語)；0 = 還沒匯入字典資料。 */
    @GetMapping("/api/dict-status")
    public StatusResponse status() {
        return new StatusResponse(entryRepository.countByGlossaryFalse());
    }
}
