package com.finlog.profile;

import com.finlog.fx.FxService;
import com.finlog.profile.dto.ProfileResponse;
import com.finlog.profile.dto.SwitchCurrencyRequest;
import com.finlog.transaction.Transaction;
import com.finlog.transaction.TransactionRepository;
import com.finlog.user.User;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Switching the main currency. Everything happens in one database transaction: all or nothing. */
@Service
@RequiredArgsConstructor
public class ProfileCurrencyService {

    private final ProfileRepository profileRepository;
    private final TransactionRepository transactionRepository;
    private final FxService fxService;
    private final ProfileService profileService;

    @Transactional
    public ProfileResponse switchCurrency(User user, SwitchCurrencyRequest request) {
        Profile profile = profileRepository
                .findByUserId(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
        String old = profile.getCurrency().toUpperCase();
        String target = request.currency().toUpperCase();
        if (old.equals(target)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, target + " is already your main currency.");
        }

        List<Transaction> transactions = transactionRepository.findByUserId(user.getId());
        if (request.mode() == SwitchCurrencyRequest.Mode.convert) {
            convert(profile, transactions, old, target);
        } else {
            keep(transactions, old, target);
        }
        profile.setCurrency(target);
        return profileService.respond(profile);
    }

    /** Plan numbers convert at today's rate. Entries keep their own amount and currency; their home value moves. */
    private void convert(Profile profile, List<Transaction> transactions, String old, String target) {
        // rates(target): 1 target = r of x, so 1 x = 1/r target.
        FxService.Rates targetRates = fxService.rates(target);
        BigDecimal planRate = FxService.homeRate(targetRates, old);
        if (planRate == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "I can't convert " + old + " to " + target + " right now.");
        }

        profile.setMonthlyIncome(times(profile.getMonthlyIncome(), planRate));
        profile.setMonthlyBudget(times(profile.getMonthlyBudget(), planRate));
        profile.setSavingsTarget(times(profile.getSavingsTarget(), planRate));
        profile.setBudgetItems(profile.getBudgetItems().stream()
                .map(i -> new BudgetItem(i.label(), times(i.amount(), planRate)))
                .toList());

        for (Transaction t : transactions) {
            BigDecimal rate = FxService.homeRate(targetRates, t.getCurrency());
            if (rate == null) {
                // The provider doesn't list this currency: carry its old home value across at today's rate.
                rate = t.getFxRate().multiply(planRate).setScale(8, RoundingMode.HALF_UP);
            }
            t.setFxRate(rate);
            t.setAmountHome(times(t.getAmount(), rate));
        }
    }

    /** Numbers stay, only the label changes: entries in the old main currency take the new one. */
    private void keep(List<Transaction> transactions, String old, String target) {
        for (Transaction t : transactions) {
            if (t.getCurrency().equalsIgnoreCase(old) || t.getCurrency().equalsIgnoreCase(target)) {
                t.setCurrency(target);
                t.setFxRate(BigDecimal.ONE);
                t.setAmountHome(t.getAmount());
            }
        }
    }

    private static BigDecimal times(BigDecimal value, BigDecimal rate) {
        return value == null ? null : value.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }
}
