package com.finlog.fx;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class FxController {

    public record RatesResponse(String base, Map<String, BigDecimal> rates, Instant asOf) {
    }

    private final FxService fxService;

    @GetMapping("/rates")
    public RatesResponse rates(@RequestParam String base) {
        if (!base.matches("[A-Za-z]{3}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "base must be a 3-letter currency code, e.g. NGN");
        }
        FxService.Rates rates = fxService.rates(base);
        return new RatesResponse(rates.base(), new TreeMap<>(rates.rates()), rates.asOf());
    }
}
