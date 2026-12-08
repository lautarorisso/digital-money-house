package com.lautarorisso.account_service.service;

import com.lautarorisso.account_service.config.DmhProperties;
import com.lautarorisso.account_service.config.DmhProperties.Merchant;
import com.lautarorisso.account_service.dto.CreatePaymentRequest;
import com.lautarorisso.account_service.dto.MerchantSalesResponse;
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
import com.lautarorisso.account_service.exception.ValidationException;
import com.lautarorisso.account_service.repository.AccountRepository;
import com.lautarorisso.account_service.repository.PaymentRepository;
import com.lautarorisso.account_service.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Merchant payments: a store asks for a charge, the wallet owner confirms it from Digital Money House, and the money
 * moves between the two accounts in one transaction, locking both rows in id order like an internal transfer.
 */
@Slf4j
@Service
public class PaymentService {

  static final BigDecimal MAX_BALANCE = new BigDecimal("9999999999.99");
  static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
  static final Duration MAX_TTL = Duration.ofDays(2);

  private final PaymentRepository payments;
  private final AccountRepository accounts;
  private final TransactionRepository transactions;
  private final PaymentNotifier notifier;
  private final DmhProperties properties;
  private final Clock clock;

  @Autowired
  public PaymentService(PaymentRepository payments, AccountRepository accounts, TransactionRepository transactions,
      PaymentNotifier notifier, DmhProperties properties) {
    this(payments, accounts, transactions, notifier, properties, Clock.systemDefaultZone());
  }

  PaymentService(PaymentRepository payments, AccountRepository accounts, TransactionRepository transactions,
      PaymentNotifier notifier, DmhProperties properties, Clock clock) {
    this.payments = payments;
    this.accounts = accounts;
    this.transactions = transactions;
    this.notifier = notifier;
    this.properties = properties;
    this.clock = clock;
  }

  /** Merchant side. Asking twice for the same pending order with the same items returns the same payment. */
  @Transactional
  public PaymentResponse create(String clientId, CreatePaymentRequest request) {
    Merchant merchant = merchant(clientId);
    LocalDateTime now = now();
    LocalDateTime expiresAt = request.expiresAt() == null ? now.plus(DEFAULT_TTL) : toLocal(request.expiresAt());
    if (!expiresAt.isAfter(now) || expiresAt.isAfter(now.plus(MAX_TTL))) {
      throw new ValidationException("expiresAt must be in the future and within 48 hours");
    }
    List<PaymentItem> items = request.items().stream()
        .map(i -> new PaymentItem(i.title(), i.quantity(), i.unitPrice()))
        .toList();
    PaymentEntity payment = new PaymentEntity(merchant.code(), request.externalReference(), request.description(),
        items, request.returnUrl(), request.orderUrl(), now, expiresAt);
    if (payment.getAmount().compareTo(MAX_BALANCE) > 0) {
      throw new ValidationException("Amount exceeds the maximum allowed");
    }
    for (PaymentEntity existing : payments.findByMerchantCodeAndExternalReferenceAndStatus(
        merchant.code(), request.externalReference(), PaymentStatus.PENDING)) {
      if (existing.effectiveStatus(now) == PaymentStatus.PENDING
          && existing.getAmount().compareTo(payment.getAmount()) == 0) {
        return toResponse(existing, now);
      }
    }
    return toResponse(payments.save(payment), now);
  }

  /** Merchant side: the source of truth a webhook points to. */
  @Transactional(readOnly = true)
  public PaymentResponse getForMerchant(String clientId, String paymentId) {
    Merchant merchant = merchant(clientId);
    PaymentEntity payment = payments.findById(paymentId)
        .filter(p -> p.getMerchantCode().equals(merchant.code()))
        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
    return toResponse(payment, now());
  }

  /**
   * Wallet side: what the confirmation page shows. Anyone signed in who holds the link may see it (the id is a
   * random UUID, as with a payment link), but only its payer sees it after it is paid.
   */
  @Transactional(readOnly = true)
  public PaymentResponse getForCheckout(String subject, String paymentId) {
    PaymentEntity payment = payments.findById(paymentId)
        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
    if (payment.getPayerAccountId() != null && !ownsAccount(subject, payment.getPayerAccountId())) {
      throw new ResourceNotFoundException("Payment not found");
    }
    return toResponse(payment, now());
  }

  /** Wallet side: pays the merchant from one of the caller's accounts. Confirming twice from the same account is a no-op. */
  @Transactional
  public PaymentResponse confirm(String subject, String paymentId, Long accountId) {
    LocalDateTime now = now();
    PaymentEntity payment = payments.findByIdForUpdate(paymentId)
        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
    if (!ownsAccount(subject, accountId)) {
      throw new ForbiddenException("You do not have access to this account");
    }
    PaymentStatus status = payment.effectiveStatus(now);
    if (status == PaymentStatus.APPROVED && accountId.equals(payment.getPayerAccountId())) {
      return toResponse(payment, now);
    }
    if (status != PaymentStatus.PENDING) {
      throw new ConflictException("Payment is " + status.name().toLowerCase() + " and can no longer be paid");
    }
    Merchant merchant = properties.byCode(payment.getMerchantCode())
        .orElseThrow(() -> new ConflictException("The merchant is no longer accepting payments"));
    Long merchantAccountId = merchantAccountId(merchant);
    if (merchantAccountId.equals(accountId)) {
      throw new ValidationException("A merchant cannot pay itself");
    }
    Locked locked = lock(accountId, merchantAccountId);
    AccountEntity payer = locked.get(accountId);
    AccountEntity store = locked.get(merchantAccountId);
    BigDecimal amount = payment.getAmount();
    if (payer.getBalance().compareTo(amount) < 0) {
      throw new InsufficientFundsException();
    }
    if (store.getBalance().add(amount).compareTo(MAX_BALANCE) > 0) {
      throw new ConflictException("The merchant account cannot receive this amount");
    }
    payer.debit(amount);
    store.credit(amount);
    transactions.save(new TransactionEntity(payer.getId(), amount.negate(), "DEBIT",
        describe("Compra en " + merchant.name(), payment), now, payer.getBalance(), store.getId()));
    transactions.save(new TransactionEntity(store.getId(), amount, "CREDIT",
        describe("Venta", payment), now, store.getBalance(), payer.getId()));
    payment.approve(payer.getId(), now);
    payments.save(payment);
    notifier.notifyAfterCommit(payment.getId());
    log.info("event=payment_approved paymentId={} merchant={} amount={}", payment.getId(), merchant.code(), amount);
    return toResponse(payment, now);
  }

  /** Wallet side: the buyer declines. The merchant is told, so it can release the order. */
  @Transactional
  public PaymentResponse reject(String subject, String paymentId) {
    LocalDateTime now = now();
    PaymentEntity payment = payments.findByIdForUpdate(paymentId)
        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
    PaymentStatus status = payment.effectiveStatus(now);
    if (status == PaymentStatus.REJECTED) {
      return toResponse(payment, now);
    }
    if (status != PaymentStatus.PENDING) {
      throw new ConflictException("Payment is " + status.name().toLowerCase() + " and can no longer be rejected");
    }
    payment.reject(now);
    payments.save(payment);
    notifier.notifyAfterCommit(payment.getId());
    log.info("event=payment_rejected paymentId={}", payment.getId());
    return toResponse(payment, now);
  }

  /** Merchant side: gives the whole amount back to the payer. Refunding a refunded payment changes nothing. */
  @Transactional
  public PaymentResponse refund(String clientId, String paymentId) {
    Merchant merchant = merchant(clientId);
    LocalDateTime now = now();
    PaymentEntity payment = payments.findByIdForUpdate(paymentId)
        .filter(p -> p.getMerchantCode().equals(merchant.code()))
        .orElseThrow(() -> new ResourceNotFoundException("Payment not found"));
    if (payment.getStatus() == PaymentStatus.REFUNDED) {
      return toResponse(payment, now);
    }
    if (payment.getStatus() != PaymentStatus.APPROVED) {
      throw new ConflictException("Only approved payments can be refunded");
    }
    Long merchantAccountId = merchantAccountId(merchant);
    Long payerAccountId = payment.getPayerAccountId();
    Locked locked = lock(payerAccountId, merchantAccountId);
    AccountEntity payer = locked.get(payerAccountId);
    AccountEntity store = locked.get(merchantAccountId);
    BigDecimal amount = payment.getAmount();
    if (store.getBalance().compareTo(amount) < 0) {
      throw new ConflictException("The merchant balance does not cover this refund");
    }
    if (payer.getBalance().add(amount).compareTo(MAX_BALANCE) > 0) {
      throw new ConflictException("The payer account cannot receive this refund");
    }
    store.debit(amount);
    payer.credit(amount);
    transactions.save(new TransactionEntity(store.getId(), amount.negate(), "DEBIT",
        describe("Reembolso", payment), now, store.getBalance(), payer.getId()));
    transactions.save(new TransactionEntity(payer.getId(), amount, "CREDIT",
        describe("Reembolso de " + merchant.name(), payment), now, payer.getBalance(), store.getId()));
    payment.refund(now);
    payments.save(payment);
    notifier.notifyAfterCommit(payment.getId());
    log.info("event=payment_refunded paymentId={} merchant={} amount={}", payment.getId(), merchant.code(), amount);
    return toResponse(payment, now);
  }

  /** Wallet side: what the owner of an account bought from merchants, newest first. */
  @Transactional(readOnly = true)
  public List<PaymentResponse> purchases(String subject, Long accountId) {
    if (!accounts.existsById(accountId)) {
      throw new ResourceNotFoundException("Account not found");
    }
    if (!ownsAccount(subject, accountId)) {
      throw new ForbiddenException("You do not have access to this account");
    }
    LocalDateTime now = now();
    return payments.findByPayerAccountIdOrderByCreatedAtDesc(accountId, PageRequest.of(0, 50)).stream()
        .map(p -> toResponse(p, now))
        .toList();
  }

  /** Wallet side: the sales of a merchant account, for whoever owns it (in the demo, the store's admin). */
  @Transactional(readOnly = true)
  public List<PaymentResponse> salesOfAccount(String subject, Long accountId) {
    AccountEntity account = accounts.findById(accountId)
        .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    if (!subject.equals(account.getOwnerSub())) {
      throw new ForbiddenException("You do not have access to this account");
    }
    Merchant merchant = properties.merchants().stream()
        .filter(m -> account.getAlias().equals(m.accountAlias()))
        .findFirst().orElse(null);
    if (merchant == null) {
      return List.of();
    }
    LocalDateTime now = now();
    return payments.findByMerchantCodeAndStatusInOrderByCreatedAtDesc(merchant.code(),
            List.of(PaymentStatus.APPROVED, PaymentStatus.REFUNDED), PageRequest.of(0, 50)).stream()
        .map(p -> toResponse(p, now))
        .toList();
  }

  /** Merchant side: its account and latest paid or refunded sales. */
  @Transactional(readOnly = true)
  public MerchantSalesResponse sales(String clientId) {
    Merchant merchant = merchant(clientId);
    AccountEntity account = accounts.findByAlias(merchant.accountAlias())
        .orElseThrow(() -> new ConflictException("Merchant account not found: " + merchant.accountAlias()));
    LocalDateTime now = now();
    List<PaymentResponse> sales = payments.findByMerchantCodeAndStatusInOrderByCreatedAtDesc(merchant.code(),
            List.of(PaymentStatus.APPROVED, PaymentStatus.REFUNDED), PageRequest.of(0, 50)).stream()
        .map(p -> toResponse(p, now))
        .toList();
    return new MerchantSalesResponse(merchant.name(), account.getAlias(), account.getCvu(), account.getBalance(), sales);
  }

  private Merchant merchant(String clientId) {
    return properties.byClientId(clientId)
        .orElseThrow(() -> new ForbiddenException("Only registered merchants can use this endpoint"));
  }

  private Long merchantAccountId(Merchant merchant) {
    return accounts.findIdByDestination(merchant.accountAlias())
        .orElseThrow(() -> new ConflictException("Merchant account not found: " + merchant.accountAlias()));
  }

  private boolean ownsAccount(String subject, Long accountId) {
    return accounts.findOwnerSubById(accountId).map(owner -> owner.equals(subject)).orElse(false);
  }

  /** Both rows locked in id order, so a payment and a transfer between the same accounts cannot deadlock. */
  private Locked lock(Long a, Long b) {
    AccountEntity first = accounts.findByIdForUpdate(Math.min(a, b))
        .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    AccountEntity second = accounts.findByIdForUpdate(Math.max(a, b))
        .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    return new Locked(first, second);
  }

  private record Locked(AccountEntity first, AccountEntity second) {
    AccountEntity get(Long id) {
      return first.getId().equals(id) ? first : second;
    }
  }

  private static String describe(String prefix, PaymentEntity payment) {
    String text = prefix + " · " + payment.getDescription();
    return text.length() > 255 ? text.substring(0, 255) : text;
  }

  PaymentResponse toResponse(PaymentEntity p, LocalDateTime now) {
    String merchantName = properties.byCode(p.getMerchantCode()).map(Merchant::name).orElse(p.getMerchantCode());
    return new PaymentResponse(p.getId(), p.effectiveStatus(now).name(), p.getMerchantCode(), merchantName,
        p.getExternalReference(), p.getDescription(), p.getAmount(),
        p.getItems().stream().map(i -> new PaymentResponse.Item(i.getTitle(), i.getQuantity(), i.getUnitPrice())).toList(),
        properties.checkoutUrl() + p.getId(), p.getReturnUrl(), p.getOrderUrl(),
        toInstant(p.getCreatedAt()), toInstant(p.getExpiresAt()), toInstant(p.getPaidAt()), toInstant(p.getRefundedAt()));
  }

  private LocalDateTime now() {
    return LocalDateTime.now(clock);
  }

  private LocalDateTime toLocal(Instant instant) {
    return LocalDateTime.ofInstant(instant, clock.getZone());
  }

  private Instant toInstant(LocalDateTime time) {
    return time == null ? null : time.atZone(clock.getZone()).toInstant();
  }
}
