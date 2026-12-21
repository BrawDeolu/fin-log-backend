package com.finlog.account;

import com.finlog.user.User;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/account")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    @DeleteMapping
    public Map<String, Object> delete(@AuthenticationPrincipal User user, @RequestBody AccountDeleteRequest request) {
        accountService.delete(user.getId(), request);
        return Map.of("ok", true);
    }
}
