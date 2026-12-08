package com.lautarorisso.account_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.lautarorisso.account_service.dto.CreatePaymentRequest;
import com.lautarorisso.account_service.dto.PaymentResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs the real migrations (they live in users-service) on MySQL, lets Hibernate validate the mapping against them,
 * and pays, refunds and double-confirms a payment with real row locks.
 */
@Testcontainers
@SpringBootTest(properties = {
    "spring.flyway.locations=filesystem:../users-service/src/main/resources/db/migration",
    "eureka.client.enabled=false",
    "spring.cloud.discovery.enabled=false",
    "MYSQL_DATABASE=test", "MYSQL_USER=test", "MYSQL_PASSWORD=test", "KEYCLOAK_REALM=test",
    "spring.jpa.show-sql=false"
})
class PaymentPersistenceTest {

  @Container
  @ServiceConnection
  static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

  @MockitoBean
  JwtDecoder jwtDecoder;

  @Autowired
  PaymentService payments;

  @Autowired
  JdbcTemplate jdbc;

  private Long buyerId;

  @BeforeEach
  void buyerWithMoney() {
    String sub = "buyer-" + System.nanoTime();
    jdbc.update("INSERT INTO users (nombre, apellido, dni, email, keycloak_sub) VALUES ('Ana', 'Paz', 1, ?, ?)",
        sub + "@test.local", sub.substring(0, Math.min(36, sub.length())));
    Long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, sub + "@test.local");
    jdbc.update("INSERT INTO accounts (alias, cvu, user_id, balance, owner_sub) VALUES (?, ?, ?, 1000.00, ?)",
        sub, String.format("%022d", userId), userId, sub);
    buyerId = jdbc.queryForObject("SELECT id FROM accounts WHERE user_id = ?", Long.class, userId);
    jdbc.update("UPDATE accounts SET balance = 0 WHERE alias = 'mostrador.tienda.online'");
  }

  private String owner() {
    return jdbc.queryForObject("SELECT owner_sub FROM accounts WHERE id = ?", String.class, buyerId);
  }

  private BigDecimal balance(String where, Object arg) {
    return jdbc.queryForObject("SELECT balance FROM accounts WHERE " + where, BigDecimal.class, arg);
  }

  private PaymentResponse newPayment(String reference) {
    return payments.create("mostrador", new CreatePaymentRequest(reference, "Pedido #" + reference,
        List.of(new CreatePaymentRequest.Item("Taza", 2, new BigDecimal("100.00")),
            new CreatePaymentRequest.Item("Mate", 1, new BigDecimal("50.00"))),
        null, "http://shop/?order=" + reference, "http://shop/#pedido/" + reference));
  }

  @Test
  void payAndRefundAgainstTheRealSchema() {
    PaymentResponse created = newPayment("100");

    PaymentResponse paid = payments.confirm(owner(), created.id(), buyerId);

    assertEquals("APPROVED", paid.status());
    assertEquals(0, new BigDecimal("750.00").compareTo(balance("id = ?", buyerId)));
    assertEquals(0, new BigDecimal("250.00").compareTo(balance("alias = ?", "mostrador.tienda.online")));
    assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM payment_items WHERE payment_id = ?", Integer.class,
        created.id()));
    List<PaymentResponse> purchases = payments.purchases(owner(), buyerId);
    assertEquals(1, purchases.size());
    assertEquals("Mate", purchases.get(0).items().get(1).title());

    payments.refund("mostrador", created.id());

    assertEquals(0, new BigDecimal("1000.00").compareTo(balance("id = ?", buyerId)));
    assertEquals(4, jdbc.queryForObject(
        "SELECT COUNT(*) FROM transactions WHERE account_id = ? OR counterparty_account_id = ?", Integer.class,
        buyerId, buyerId));
    assertEquals("REFUNDED", payments.getForMerchant("mostrador", created.id()).status());
  }

  @Test
  void twoConfirmationsAtOnceChargeOnce() throws Exception {
    PaymentResponse created = newPayment("200");
    String owner = owner();
    Callable<String> confirm = () -> payments.confirm(owner, created.id(), buyerId).status();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<String>> results = pool.invokeAll(List.of(confirm, confirm));
      for (Future<String> result : results) {
        assertEquals("APPROVED", result.get());
      }
    } finally {
      pool.shutdown();
    }
    assertEquals(0, new BigDecimal("750.00").compareTo(balance("id = ?", buyerId)));
  }
}
