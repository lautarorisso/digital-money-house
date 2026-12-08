package com.lautarorisso.account_service.service;

import com.lautarorisso.account_service.config.DmhProperties;
import com.lautarorisso.account_service.config.DmhProperties.Merchant;
import com.lautarorisso.account_service.entity.PaymentEntity;
import com.lautarorisso.account_service.repository.PaymentRepository;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Tells a merchant that one of its payments changed. The body carries only the payment id; the merchant reads the
 * payment back with its own credentials, so a forged or replayed notification cannot change anything by itself.
 *
 * <p>Headers: {@code x-request-id} and {@code x-signature: ts=<epoch seconds>,v1=<hex>}, where v1 is
 * HMAC-SHA256(webhookSecret, "id:{paymentId};request-id:{x-request-id};ts:{ts};").
 *
 * <p>Delivery is at least once: the change is stored with {@code nextNotifyAt} in the same transaction, sent right
 * after commit, and retried with backoff by {@link #retryDue()} until the merchant answers 2xx or attempts run out.
 */
@Slf4j
@Component
public class PaymentNotifier {

  static final int MAX_ATTEMPTS = 12;

  private final PaymentRepository payments;
  private final DmhProperties properties;
  private final TransactionTemplate tx;
  private final RestClient client;

  public PaymentNotifier(PaymentRepository payments, DmhProperties properties,
      PlatformTransactionManager transactionManager) {
    this.payments = payments;
    this.properties = properties;
    this.tx = new TransactionTemplate(transactionManager);
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(Duration.ofSeconds(5));
    requestFactory.setReadTimeout(Duration.ofSeconds(10));
    this.client = RestClient.builder().requestFactory(requestFactory).build();
  }

  /** Sends the notification once the surrounding transaction commits (or right away outside one). */
  public void notifyAfterCommit(String paymentId) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
          CompletableFuture.runAsync(() -> deliver(paymentId));
        }
      });
    } else {
      CompletableFuture.runAsync(() -> deliver(paymentId));
    }
  }

  @Scheduled(fixedDelayString = "${dmh.webhook-retry-ms:30000}", initialDelay = 30000)
  public void retryDue() {
    for (String id : payments.findIdsToNotify(LocalDateTime.now(), PageRequest.of(0, 20))) {
      deliver(id);
    }
  }

  void deliver(String paymentId) {
    try {
      PaymentEntity payment = payments.findById(paymentId).orElse(null);
      if (payment == null || payment.getNextNotifyAt() == null) {
        return;
      }
      Merchant merchant = properties.byCode(payment.getMerchantCode()).orElse(null);
      if (merchant == null || merchant.webhookUrl() == null || merchant.webhookUrl().isBlank()) {
        // Nothing to notify: the merchant polls instead. Stop retrying.
        record(paymentId, true);
        return;
      }
      boolean delivered = send(merchant, paymentId);
      record(paymentId, delivered);
    } catch (RuntimeException e) {
      log.error("event=webhook_error paymentId={} error={}", paymentId, e.toString());
    }
  }

  private boolean send(Merchant merchant, String paymentId) {
    String requestId = UUID.randomUUID().toString();
    String ts = String.valueOf(System.currentTimeMillis() / 1000);
    String signature = "ts=" + ts + ",v1=" + sign(merchant.webhookSecret(), paymentId, requestId, ts);
    try {
      client.post().uri(merchant.webhookUrl())
          .header("x-request-id", requestId)
          .header("x-signature", signature)
          .body(Map.of("type", "payment", "action", "payment.updated", "data", Map.of("id", paymentId)))
          .retrieve()
          .toBodilessEntity();
      log.info("event=webhook_delivered paymentId={} merchant={}", paymentId, merchant.code());
      return true;
    } catch (RestClientException e) {
      log.warn("event=webhook_failed paymentId={} merchant={} error={}", paymentId, merchant.code(), e.getMessage());
      return false;
    }
  }

  private void record(String paymentId, boolean delivered) {
    tx.executeWithoutResult(status -> payments.findById(paymentId).ifPresent(payment -> {
      if (delivered) {
        payment.notificationDelivered();
      } else if (payment.getNotifyAttempts() + 1 >= MAX_ATTEMPTS) {
        log.error("event=webhook_gave_up paymentId={} attempts={}", paymentId, MAX_ATTEMPTS);
        payment.notificationDelivered();
      } else {
        payment.notificationFailed(LocalDateTime.now().plus(backoff(payment.getNotifyAttempts() + 1)));
      }
      payments.save(payment);
    }));
  }

  /** 30 s, 1 min, 2 min ... capped at 1 hour. */
  static Duration backoff(int attempt) {
    long seconds = 30L << Math.min(attempt - 1, 7);
    return Duration.ofSeconds(Math.min(seconds, 3600));
  }

  static String sign(String secret, String paymentId, String requestId, String ts) {
    String manifest = "id:" + paymentId.toLowerCase() + ";request-id:" + requestId + ";ts:" + ts + ";";
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(manifest.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
