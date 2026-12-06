package com.clark.bilibili.ops;

import java.time.Instant;

import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.clark.bilibili.api.FallbackVideoSource;
import com.clark.bilibili.state.AppKeyStore;

/**
 * 手動查看／更新 app 端簽名用的 appkey、appsec。
 * <p>
 * appkey 是逆向而來的公開常數，B站隨時可能停用（見 {@code AppApiClient}、
 * {@link FallbackVideoSource} 的冷卻機制）。停用當下要能立刻換一組，不必重新編譯部署。
 */
@RestController
@RequestMapping("/api/appkey")
public class AppKeyController {

    private final AppKeyStore store;
    private final FallbackVideoSource source;

    public AppKeyController(AppKeyStore store, FallbackVideoSource source) {
        this.store = store;
        this.source = source;
    }

    public record View(String appkey, String appsec, boolean custom, Instant updatedAt) {
    }

    public record UpdateRequest(String appkey, String appsec) {
    }

    @GetMapping
    public View current() {
        return new View(store.appkey(), store.appsec(), store.isCustom(), store.updatedAt());
    }

    @PutMapping
    public ResponseEntity<View> update(@RequestBody(required = false) UpdateRequest request) {
        if (request == null || !StringUtils.hasText(request.appkey()) || !StringUtils.hasText(request.appsec())) {
            return ResponseEntity.badRequest().build();
        }
        store.update(request.appkey(), request.appsec());
        // 手動換 key 通常就是因為已經知道舊的被停用、新的備妥了，不該還要再乾等冷卻期滿
        source.clearPrimaryCooldown();
        return ResponseEntity.ok(current());
    }

    @PostMapping("/reset")
    public View reset() {
        store.reset();
        source.clearPrimaryCooldown();
        return current();
    }
}
