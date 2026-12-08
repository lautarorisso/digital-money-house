package com.lautarorisso.account_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lautarorisso.account_service.config.DmhProperties;
import com.lautarorisso.account_service.dto.InternalTransferRequest;
import com.lautarorisso.account_service.entity.AccountEntity;
import com.lautarorisso.account_service.exception.ValidationException;
import com.lautarorisso.account_service.repository.AccountRepository;
import com.lautarorisso.account_service.repository.TransactionRepository;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InternalTransferServiceTest {

  @Mock AccountRepository accounts;
  @Mock TransactionRepository transactions;

  @Test
  void theStoresSettlementAccountOnlySendsMoneyAsRefunds() throws Exception {
    DmhProperties merchants = new DmhProperties(null, List.of(new DmhProperties.Merchant(
        "mostrador", "Mostrador", "mostrador", "mostrador.tienda.online", null, null)));
    InternalTransferService service = new InternalTransferService(accounts, transactions, merchants);
    AccountEntity store = account(1L, "mostrador.tienda.online", "store-sub", "500.00");
    AccountEntity visitor = account(2L, "farol.trigo.ancla", "visitor-sub", "0.00");
    when(accounts.findOwnerSubById(1L)).thenReturn(Optional.of("store-sub"));
    when(accounts.findIdByDestination("farol.trigo.ancla")).thenReturn(Optional.of(2L));
    when(accounts.findByIdForUpdate(1L)).thenReturn(Optional.of(store));
    when(accounts.findByIdForUpdate(2L)).thenReturn(Optional.of(visitor));

    assertThrows(ValidationException.class, () -> service.transfer(1L, "store-sub",
        new InternalTransferRequest("farol.trigo.ancla", new BigDecimal("100.00"))));

    assertEquals(new BigDecimal("500.00"), store.getBalance());
    verify(transactions, never()).save(any());
  }

  private static AccountEntity account(Long id, String alias, String owner, String balance) throws Exception {
    AccountEntity account = new AccountEntity(id, String.format("%022d", id), alias, owner);
    Field field = AccountEntity.class.getDeclaredField("id");
    field.setAccessible(true);
    field.set(account, id);
    account.credit(new BigDecimal(balance));
    return account;
  }
}
