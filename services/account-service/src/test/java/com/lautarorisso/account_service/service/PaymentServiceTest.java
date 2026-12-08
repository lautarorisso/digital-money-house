package com.lautarorisso.account_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lautarorisso.account_service.config.DmhProperties;
import com.lautarorisso.account_service.dto.CreatePaymentRequest;
import com.lautarorisso.account_service.dto.PaymentResponse;
import com.lautarorisso.account_service.entity.AccountEntity;
import com.lautarorisso.account_service.entity.PaymentEntity;
import com.lautarorisso.account_service.entity.PaymentItem;
import com.lautarorisso.account_service.entity.PaymentStatus;
import com.lautarorisso.account_service.entity.TransactionEntity;
import com.lautarorisso.account_service.exception.ConflictException;
import com.lautarorisso.account_service.exception.ForbiddenException;
import com.lautarorisso.account_service.exception.InsufficientFundsException;
import com.lautarorisso.account_service.exception.ResourceNotFoundException;
import com.lautarorisso.account_service.repository.AccountRepository;
import com.lautarorisso.account_service.repository.PaymentRepository;
import com.lautarorisso.account_service.repository.TransactionRepository;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-08T15:00:00Z");
  private static final String ALIAS = "mostrador.tienda.online";

  @Mock PaymentRepository payments;
  @Mock AccountRepository accounts;
  @Mock TransactionRepository transactions;
  @Mock PaymentNotifier notifier;

  private PaymentService service;
  private AccountEntity buyer;
  private AccountEntity store;

  @BeforeEach
  void setUp() throws Exception {
    DmhProperties properties = new DmhProperties("http://wallet/pagar/", List.of(new DmhProperties.Merchant(
        "mostrador", "Mostrador", "mostrador", ALIAS, "http://shop/api/payments/webhook", "secret")));
    service = new PaymentService(payments, accounts, transactions, notifier, properties,
        Clock.fixed(NOW, ZoneOffset.UTC));
    buyer = account(4L, "buyer-sub", "1000.00");
    store = account(9L, "merchant-mostrador", "0.00");
  }

  @Test
  void onlyRegisteredMerchantsCreatePayments() {
    assertThrows(ForbiddenException.class, () -> service.create("dmh-frontend", request("12", null)));
    verify(payments, never()).save(any());
  }

  @Test
  void createComputesTheAmountFromTheItemsAndLinksToTheCheckout() {
    when(payments.save(any())).thenAnswer(inv -> inv.getArgument(0));
    PaymentResponse response = service.create("mostrador", request("12", null));
    assertEquals(new BigDecimal("250.00"), response.amount());
    assertEquals("PENDING", response.status());
    assertEquals("http://wallet/pagar/" + response.id(), response.checkoutUrl());
    assertEquals(NOW.plus(Duration.ofMinutes(30)), response.expiresAt());
  }

  @Test
  void askingAgainForThePendingOrderReturnsTheSamePayment() {
    PaymentEntity existing = pending("12", now().plusMinutes(10));
    when(payments.findByMerchantCodeAndExternalReferenceAndStatus("mostrador", "12", PaymentStatus.PENDING))
        .thenReturn(List.of(existing));
    assertEquals(existing.getId(), service.create("mostrador", request("12", null)).id());
    verify(payments, never()).save(any());
  }

  @Test
  void createRejectsDeadlinesInThePastOrTooFarAway() {
    assertThrows(RuntimeException.class, () -> service.create("mostrador", request("12", NOW.minusSeconds(1))));
    assertThrows(RuntimeException.class,
        () -> service.create("mostrador", request("12", NOW.plus(Duration.ofDays(3)))));
  }

  @Test
  void confirmMovesTheMoneyAndNotifiesTheMerchant() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    stubConfirm(payment);
    PaymentResponse response = service.confirm("buyer-sub", payment.getId(), 4L);

    assertEquals("APPROVED", response.status());
    assertEquals(new BigDecimal("750.00"), buyer.getBalance());
    assertEquals(new BigDecimal("250.00"), store.getBalance());
    assertEquals(4L, payment.getPayerAccountId());
    assertEquals(now(), payment.getNextNotifyAt());
    ArgumentCaptor<TransactionEntity> saved = ArgumentCaptor.forClass(TransactionEntity.class);
    verify(transactions, org.mockito.Mockito.times(2)).save(saved.capture());
    TransactionEntity debit = saved.getAllValues().get(0);
    assertEquals("DEBIT", debit.getType());
    assertEquals(new BigDecimal("-250.00"), debit.getAmount());
    assertEquals("Compra en Mostrador · Pedido #12", debit.getDescription());
    assertEquals(9L, debit.getCounterpartyAccountId());
    verify(notifier).notifyAfterCommit(payment.getId());
  }

  @Test
  void confirmWithoutEnoughBalanceChangesNothing() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    buyer = account(4L, "buyer-sub", "100.00");
    stubConfirm(payment);
    assertThrows(InsufficientFundsException.class, () -> service.confirm("buyer-sub", payment.getId(), 4L));
    assertEquals(PaymentStatus.PENDING, payment.getStatus());
    assertEquals(new BigDecimal("0.00"), store.getBalance());
    verify(notifier, never()).notifyAfterCommit(anyString());
  }

  @Test
  void anExpiredPaymentCannotBePaid() {
    PaymentEntity payment = pending("12", now().minusSeconds(1));
    when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
    when(accounts.findOwnerSubById(4L)).thenReturn(Optional.of("buyer-sub"));
    assertThrows(ConflictException.class, () -> service.confirm("buyer-sub", payment.getId(), 4L));
  }

  @Test
  void nobodyPaysFromSomeoneElsesAccount() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
    when(accounts.findOwnerSubById(4L)).thenReturn(Optional.of("buyer-sub"));
    assertThrows(ForbiddenException.class, () -> service.confirm("intruder", payment.getId(), 4L));
  }

  @Test
  void confirmingTwiceFromTheSameAccountChargesOnce() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    stubConfirm(payment);
    service.confirm("buyer-sub", payment.getId(), 4L);
    service.confirm("buyer-sub", payment.getId(), 4L);
    assertEquals(new BigDecimal("750.00"), buyer.getBalance());
  }

  @Test
  void refundGivesTheMoneyBackOnce() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    stubConfirm(payment);
    service.confirm("buyer-sub", payment.getId(), 4L);

    PaymentResponse refunded = service.refund("mostrador", payment.getId());
    service.refund("mostrador", payment.getId());

    assertEquals("REFUNDED", refunded.status());
    assertEquals(new BigDecimal("1000.00"), buyer.getBalance());
    assertEquals(new BigDecimal("0.00"), store.getBalance());
    verify(transactions, org.mockito.Mockito.times(4)).save(any());
  }

  @Test
  void onlyApprovedPaymentsAreRefunded() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
    assertThrows(ConflictException.class, () -> service.refund("mostrador", payment.getId()));
  }

  @Test
  void aPaidPaymentIsOnlyVisibleToItsPayer() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    stubConfirm(payment);
    service.confirm("buyer-sub", payment.getId(), 4L);
    when(payments.findById(payment.getId())).thenReturn(Optional.of(payment));

    assertEquals("APPROVED", service.getForCheckout("buyer-sub", payment.getId()).status());
    assertThrows(ResourceNotFoundException.class, () -> service.getForCheckout("someone", payment.getId()));
  }

  @Test
  void rejectingTellsTheMerchant() {
    PaymentEntity payment = pending("12", now().plusMinutes(10));
    when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
    assertEquals("REJECTED", service.reject("buyer-sub", payment.getId()).status());
    assertNull(payment.getPayerAccountId());
    verify(notifier).notifyAfterCommit(payment.getId());
  }

  @Test
  void signatureMatchesTheSchemeTheShopVerifies() {
    assertEquals("c6caf76a1cdcd638925e02c302bdd1bf07772b19d7b6ad12007f270e38a0a347",
        PaymentNotifier.sign("secret", "ABC-123", "req-1", "1700000000"));
    assertEquals(Duration.ofSeconds(30), PaymentNotifier.backoff(1));
    assertEquals(Duration.ofHours(1), PaymentNotifier.backoff(20));
  }

  private void stubConfirm(PaymentEntity payment) {
    when(payments.findByIdForUpdate(payment.getId())).thenReturn(Optional.of(payment));
    when(accounts.findOwnerSubById(4L)).thenReturn(Optional.of("buyer-sub"));
    when(accounts.findIdByDestination(ALIAS)).thenReturn(Optional.of(9L));
    org.mockito.Mockito.lenient().when(accounts.findByIdForUpdate(4L)).thenAnswer(inv -> Optional.of(buyer));
    org.mockito.Mockito.lenient().when(accounts.findByIdForUpdate(9L)).thenAnswer(inv -> Optional.of(store));
  }

  private static LocalDateTime now() {
    return LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
  }

  private static PaymentEntity pending(String reference, LocalDateTime expiresAt) {
    return new PaymentEntity("mostrador", reference, "Pedido #" + reference,
        List.of(new PaymentItem("Taza", 2, new BigDecimal("100.00")), new PaymentItem("Mate", 1, new BigDecimal("50.00"))),
        null, null, now().minusMinutes(1), expiresAt);
  }

  private static CreatePaymentRequest request(String reference, Instant expiresAt) {
    return new CreatePaymentRequest(reference, "Pedido #" + reference,
        List.of(new CreatePaymentRequest.Item("Taza", 2, new BigDecimal("100.00")),
            new CreatePaymentRequest.Item("Mate", 1, new BigDecimal("50.00"))),
        expiresAt, null, null);
  }

  private static AccountEntity account(Long id, String owner, String balance) throws RuntimeException {
    AccountEntity account = new AccountEntity(id, "000000000000000000000" + id, "alias." + id, owner);
    try {
      Field idField = AccountEntity.class.getDeclaredField("id");
      idField.setAccessible(true);
      idField.set(account, id);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
    account.credit(new BigDecimal(balance));
    return account;
  }
}
