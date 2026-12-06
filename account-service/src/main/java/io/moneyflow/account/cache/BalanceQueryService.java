package io.moneyflow.account.cache;

import io.moneyflow.account.account.Account;
import io.moneyflow.account.account.AccountAccessDeniedException;
import io.moneyflow.account.account.AccountService;
import io.moneyflow.account.account.BalanceResponse;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Ответ на GET /accounts/{id}/balance. Не транзакционный: при попадании в кэш соединение с базой не берётся.
 * Владелец проверяется и при попадании. Отсутствующий счёт и чужой счёт не кэшируются (ошибка бросается до записи).
 */
@Service
public class BalanceQueryService {

    private final AccountService accounts;
    private final BalanceCache cache;

    public BalanceQueryService(AccountService accounts, BalanceCache cache) {
        this.accounts = accounts;
        this.cache = cache;
    }

    public BalanceResponse getBalance(UUID accountId, UUID userId) {
        if (!cache.enabled()) {
            return BalanceResponse.from(accounts.getOwnedAccount(accountId, userId));
        }
        BalanceCache.Lookup lookup = cache.find(accountId);
        if (lookup.status() == BalanceCache.Lookup.Status.HIT) {
            CachedBalance value = lookup.value();
            if (!value.ownerId().equals(userId)) {
                throw new AccountAccessDeniedException();
            }
            return new BalanceResponse(accountId, value.currency(), value.balance());
        }
        // 404 и 403 бросаются здесь, до записи в кэш
        Account account = accounts.getOwnedAccount(accountId, userId);
        // после ошибки чтения Redis, вероятно, недоступен: вторая попытка стоила бы ещё одного таймаута
        if (lookup.status() == BalanceCache.Lookup.Status.MISS) {
            cache.putIfNewer(account);
        }
        return BalanceResponse.from(account);
    }
}
