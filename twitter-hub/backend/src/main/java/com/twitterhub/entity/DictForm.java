package com.twitterhub.entity;

import jakarta.persistence.*;

/** 詞形變化對照：running → run、models → model 這類，由變化形找回原形。 */
@Entity
@Table(name = "dict_form")
public class DictForm {

    /** 變化後的單字(全小寫) */
    @Id
    @Column(name = "form", length = 100)
    private String form;

    /** 原形(全小寫) */
    @Column(name = "lemma", nullable = false, length = 100)
    private String lemma;

    public String getForm() { return form; }
    public void setForm(String form) { this.form = form; }
    public String getLemma() { return lemma; }
    public void setLemma(String lemma) { this.lemma = lemma; }
}
