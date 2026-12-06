package com.twitterhub.controller;

import com.twitterhub.dto.SetXCredentialRequest;
import com.twitterhub.dto.XCredentialResponse;
import com.twitterhub.service.XCredentialService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** X 登入憑證管理。全部需要登入(SecurityConfig 預設規則)；token 只進不出。 */
@RestController
@RequestMapping("/api/x-credential")
public class XCredentialController {

    private final XCredentialService service;

    public XCredentialController(XCredentialService service) {
        this.service = service;
    }

    @GetMapping
    public XCredentialResponse status() {
        return XCredentialResponse.from(service.get());
    }

    /** 設定(或更換)auth_token。儲存後狀態為 UNVERIFIED，排程下一次用到時會自動驗證。 */
    @PutMapping
    public XCredentialResponse set(@Valid @RequestBody SetXCredentialRequest req) {
        try {
            return XCredentialResponse.from(service.setToken(req.authToken));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @DeleteMapping
    public XCredentialResponse clear() {
        return XCredentialResponse.from(service.clear());
    }
}
