package com.twitterhub.entity;

import jakarta.persistence.*;

/**
 * 離線英中字典的一個單字(資料來自 ECDICT 或自己維護的 AI 術語表)。
 * 英文貼文上滑鼠移到單字時，用它顯示音標與中文意思；查字不會連到外部服務。
 */
@Entity
@Table(name = "dict_entry")
public class DictEntry {

    /** 單字(全小寫) */
    @Id
    @Column(length = 100)
    private String word;

    @Column(length = 200)
    private String phonetic;

    /** 中文釋義，一行一個詞性/意思 */
    @Column(length = 4000)
    private String translation;

    /** 詞形變化，ECDICT 格式 "p:ran/d:run/i:running/3:runs"；術語表沒有 */
    @Column(length = 500)
    private String exchange;

    /** 考試等級標籤，空白分隔，例如 "gk cet4 ielts" */
    @Column(length = 200)
    private String tag;

    /** 自己維護的術語(優先於一般字典顯示) */
    private boolean glossary;

    public String getWord() { return word; }
    public void setWord(String word) { this.word = word; }
    public String getPhonetic() { return phonetic; }
    public void setPhonetic(String phonetic) { this.phonetic = phonetic; }
    public String getTranslation() { return translation; }
    public void setTranslation(String translation) { this.translation = translation; }
    public String getExchange() { return exchange; }
    public void setExchange(String exchange) { this.exchange = exchange; }
    public String getTag() { return tag; }
    public void setTag(String tag) { this.tag = tag; }
    public boolean isGlossary() { return glossary; }
    public void setGlossary(boolean glossary) { this.glossary = glossary; }
}
