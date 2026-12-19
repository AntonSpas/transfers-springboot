package io.moneyflow.account.account;

import jakarta.persistence.LockModeType;
import io.moneyflow.account.auth.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    List<Account> findByOwnerId(UUID ownerId);

    /**
     * Счета в валюте у пользователя с этой почтой (регистр не важен), самый старый первым. Пользователь и счёт
     * соединяются одним запросом: и отсутствие пользователя, и отсутствие счёта дают пустой результат за одно
     * обращение к базе. {@code lower(email)} совпадает с индексом {@code uq_users_email_lower}.
     */
    @Query("select a from Account a, User u where a.ownerId = u.id and lower(u.email) = lower(:email) "
            + "and a.currency = :currency order by a.createdAt, a.id")
    List<Account> findByOwnerEmailAndCurrency(@Param("email") String email, @Param("currency") String currency,
                                              Pageable pageable);

    /** Счета владельца в устойчивом порядке: валюта, время открытия, id. */
    List<Account> findByOwnerIdOrderByCurrencyAscCreatedAtAscIdAsc(UUID ownerId);

    /**
     * SELECT ... FOR UPDATE: параллельные списания одного счёта выстраиваются в очередь на уровне БД,
     * без повторных попыток, как при одном лишь @Version. @Version остаётся как вторая линия защиты.
     * Вызывать только внутри транзакции.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Блокирует несколько счетов сразу (для перевода: списание + зачисление).
     * Порядок по id единый для всех транзакций — это исключает взаимную блокировку (deadlock),
     * когда два перевода A→B и B→A идут одновременно.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> findAllByIdForUpdate(@Param("ids") Collection<UUID> ids);
}
