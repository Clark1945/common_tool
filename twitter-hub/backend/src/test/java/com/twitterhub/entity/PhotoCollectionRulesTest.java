package com.twitterhub.entity;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhotoCollectionRulesTest {

    @Test
    void first標記不影響規則本體只標出只收第一張的規則() {
        PhotoCollection c = new PhotoCollection();
        c.setKeywords("【艦船紹介】::first\n【お知らせ】\n甲&&乙 ::first");
        assertEquals(List.of("【艦船紹介】", "【お知らせ】", "甲&&乙"), c.keywordList());
        assertEquals(Set.of("【艦船紹介】", "甲&&乙"), c.firstImageOnlyRules());
    }

    @Test
    void 沒有標記就沒有只收第一張的規則() {
        PhotoCollection c = new PhotoCollection();
        c.setKeywords("A\nB");
        assertEquals(Set.of(), c.firstImageOnlyRules());
    }
}
