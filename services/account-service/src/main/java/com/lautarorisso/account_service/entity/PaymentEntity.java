package com.lautarorisso.account_service.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A charge a merchant asks a wallet to pay. The merchant creates it, the wallet owner confirms or rejects it, and
 * the merchant is told about every change through a signed webhook (see {@code nextNotifyAt}).
 */
@Entity
@Table(name = "payments")
@Getter
@NoArgsConstructor
public class PaymentEntity {

  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "merchant_code", nullable = false, length = 40)
  private String merchantCode;

  @Column(name = "external_reference", nullable = false, length = 64)
  private String externalReference;

  @Column(name = "description", nullable = false, length = 255)
  private String description;

  @Column(name = "amount", nullable = false, precision = 12, scale = 2)
  private BigDecimal amount;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 20)
  private PaymentStatus status;

  @Column(name = "payer_account_id")
  private Long payerAccountId;

  @Column(name = "return_url", length = 500)
  private String returnUrl;

  @Column(name = "order_url", length = 500)
  private String orderUrl;

  @Column(name = "created_at", nullable = false)
  private LocalDateTime createdAt;

  @Column(name = "expires_at", nullable = false)
  private LocalDateTime expiresAt;

  @Column(name = "paid_at")
  private LocalDateTime paidAt;

  @Column(name = "refunded_at")
  private LocalDateTime refundedAt;

  @Column(name = "notify_attempts", nullable = false)
  private int notifyAttempts;

  /** When the merchant should next be notified; null once it acknowledged the latest change (or gave up). */
  @Column(name = "next_notify_at")
  private LocalDateTime nextNotifyAt;

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(name = "payment_items", joinColumns = @JoinColumn(name = "payment_id"))
  @OrderColumn(name = "item_index")
  private List<PaymentItem> items = new ArrayList<>();

  public PaymentEntity(String merchantCode, String externalReference, String description, List<PaymentItem> items,
      String returnUrl, String orderUrl, LocalDateTime now, LocalDateTime expiresAt) {
    this.id = UUID.randomUUID().toString();
    this.merchantCode = merchantCode;
    this.externalReference = externalReference;
    this.description = description;
    this.items = new ArrayList<>(items);
    this.amount = items.stream().map(PaymentItem::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    this.status = PaymentStatus.PENDING;
    this.returnUrl = returnUrl;
    this.orderUrl = orderUrl;
    this.createdAt = now;
    this.expiresAt = expiresAt;
  }

  /** The status as callers should see it: a pending payment past its deadline is expired even before anyone saves it. */
  public PaymentStatus effectiveStatus(LocalDateTime now) {
    return status == PaymentStatus.PENDING && !now.isBefore(expiresAt) ? PaymentStatus.EXPIRED : status;
  }

  public void approve(Long payerAccountId, LocalDateTime now) {
    requireStatus(PaymentStatus.PENDING);
    this.payerAccountId = payerAccountId;
    this.status = PaymentStatus.APPROVED;
    this.paidAt = now;
    scheduleNotification(now);
  }

  public void reject(LocalDateTime now) {
    requireStatus(PaymentStatus.PENDING);
    this.status = PaymentStatus.REJECTED;
    scheduleNotification(now);
  }

  public void refund(LocalDateTime now) {
    requireStatus(PaymentStatus.APPROVED);
    this.status = PaymentStatus.REFUNDED;
    this.refundedAt = now;
    scheduleNotification(now);
  }

  public void notificationDelivered() {
    this.nextNotifyAt = null;
    this.notifyAttempts = 0;
  }

  public void notificationFailed(LocalDateTime retryAt) {
    this.notifyAttempts++;
    this.nextNotifyAt = retryAt;
  }

  private void scheduleNotification(LocalDateTime now) {
    this.notifyAttempts = 0;
    this.nextNotifyAt = now;
  }

  private void requireStatus(PaymentStatus expected) {
    if (status != expected) {
      throw new IllegalStateException("Payment is " + status + ", expected " + expected);
    }
  }
}
