package com.lautarorisso.users_service.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lautarorisso.users_service.client.AccountClient;
import com.lautarorisso.users_service.client.KeycloakClient;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The reset against the real schema (all migrations) on MySQL. */
@Testcontainers
@SpringBootTest(properties = {
    "demo.enabled=true",
    "eureka.client.enabled=false",
    "spring.cloud.discovery.enabled=false",
    "MYSQL_DATABASE=test", "MYSQL_USER=test", "MYSQL_PASSWORD=test", "KEYCLOAK_REALM=test",
    "KEYCLOAK_BASE_URL=http://localhost", "KEYCLOAK_BACKEND_CLIENT_ID=b", "KEYCLOAK_BACKEND_CLIENT_SECRET=s",
    "KEYCLOAK_FRONTEND_CLIENT_ID=f", "spring.jpa.show-sql=false"
})
class DemoWalletResetTest {

  @Container
  @ServiceConnection
  static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

  @MockitoBean KeycloakClient keycloak;
  @MockitoBean AccountClient accountClient;
  @MockitoBean JwtDecoder jwtDecoder;

  @Autowired DemoWalletReset reset;
  @Autowired JdbcTemplate jdbc;

  private long store;

  @BeforeEach
  void setUp() {
    when(keycloak.getServiceAccountToken()).thenReturn("token");
    store = jdbc.queryForObject("SELECT id FROM accounts WHERE alias = 'mostrador.tienda.online'", Long.class);
  }

  private long wallet(String email, String sub, String balance) {
    jdbc.update("INSERT INTO users (nombre, apellido, dni, email, keycloak_sub) VALUES ('A', 'B', 1, ?, ?)", email, sub);
    long user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    jdbc.update("INSERT INTO accounts (alias, cvu, user_id, balance, owner_sub) VALUES (?, ?, ?, ?, ?)",
        sub, String.format("%022d", 9_000_000L + user), user, new BigDecimal(balance), sub);
    return jdbc.queryForObject("SELECT id FROM accounts WHERE user_id = ?", Long.class, user);
  }

  private void movement(long account, String amount, Long counterparty) {
    jdbc.update("""
        INSERT INTO transactions (account_id, amount, type, description, transaction_date, balance_after, counterparty_account_id)
        VALUES (?, ?, 'DEBIT', 'x', NOW(), 0, ?)""", account, new BigDecimal(amount), counterparty);
  }

  @Test
  void deletesDemoWalletsAndKeepsEveryoneElse() {
    long demo = wallet("visitante.1@demo.dmh", "demo-sub-1", "1000.00");
    long real = wallet("ana@example.com", "real-sub-1", "500.00");
    jdbc.update("INSERT INTO cards (card_number, type, account_id) VALUES ('4500000000000001', 'DEBIT', ?)", demo);
    movement(demo, "-100.00", store);
    movement(store, "100.00", demo);
    movement(real, "-50.00", demo);
    jdbc.update("""
        INSERT INTO payments (id, merchant_code, external_reference, description, amount, status, payer_account_id,
          created_at, expires_at, notify_attempts) VALUES ('p-1', 'mostrador', '1', 'Pedido #1', 100, 'APPROVED', ?, NOW(), NOW(), 0)""", demo);
    jdbc.update("INSERT INTO payment_items (payment_id, item_index, title, quantity, unit_price) VALUES ('p-1', 0, 'Mate', 1, 100)");
    jdbc.update("""
        INSERT INTO payments (id, merchant_code, external_reference, description, amount, status,
          created_at, expires_at, notify_attempts) VALUES ('p-old', 'mostrador', '2', 'Pedido #2', 10, 'PENDING',
          NOW() - INTERVAL 2 HOUR, NOW() - INTERVAL 1 HOUR, 0)""");

    assertEquals(1, reset.reset());

    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email LIKE '%@demo.dmh'", Integer.class));
    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE id = ?", Integer.class, demo));
    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM cards", Integer.class));
    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM payments", Integer.class));
    assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE id = ?", Integer.class, real));
    // The store's sale and the real user's transfer stay, without pointing at the deleted wallet.
    assertEquals(1, jdbc.queryForObject(
        "SELECT COUNT(*) FROM transactions WHERE account_id = ? AND counterparty_account_id IS NULL", Integer.class, store));
    assertEquals(1, jdbc.queryForObject(
        "SELECT COUNT(*) FROM transactions WHERE account_id = ? AND counterparty_account_id IS NULL", Integer.class, real));
    verify(keycloak).deleteUser("token", "demo-sub-1");
    verify(keycloak, never()).deleteUser("token", "real-sub-1");

    assertEquals(0, reset.reset());
    verify(keycloak).getServiceAccountToken();
    verify(keycloak, never()).deleteUser(any(), org.mockito.ArgumentMatchers.eq("real-sub-1"));
  }
}
