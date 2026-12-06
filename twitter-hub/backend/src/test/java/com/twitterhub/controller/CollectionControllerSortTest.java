package com.twitterhub.controller;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class CollectionControllerSortTest {

    @Test
    void newest是發文時間由新到舊() {
        Sort sort = CollectionController.sortFor("newest");
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("postedAt").getDirection());
    }

    @Test
    void oldest是發文時間由舊到新() {
        Sort sort = CollectionController.sortFor("oldest");
        assertEquals(Sort.Direction.ASC, sort.getOrderFor("postedAt").getDirection());
    }

    @Test
    void 同一則貼文的多張圖兩種排序都照圖片順序_並用id穩定翻頁() {
        for (String key : new String[]{"newest", "oldest"}) {
            Sort sort = CollectionController.sortFor(key);
            assertEquals(Sort.Direction.ASC, sort.getOrderFor("imageIndex").getDirection(), key);
            assertEquals(Sort.Direction.ASC, sort.getOrderFor("id").getDirection(), key);
        }
    }

    @Test
    void 不支援的排序回400() {
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> CollectionController.sortFor("random"));
        assertEquals(400, e.getStatusCode().value());
    }
}
