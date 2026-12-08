package com.lautarorisso.users_service.demo;

import com.lautarorisso.users_service.client.KeycloakClient;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Public demo: the frontend gives every visitor a throwaway wallet ({@value #DEMO_EMAIL_DOMAIN} emails). Every six
 * hours they are deleted with everything that hangs from them: cards, movements, purchases and the Keycloak identity.
 * Movements of other accounts that pointed at a demo wallet (for example the store's sales) stay, without the link,
 * so their balances still add up.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "demo.enabled", havingValue = "true")
public class DemoWalletReset {

  public static final String DEMO_EMAIL_DOMAIN = "demo.dmh";

  private final NamedParameterJdbcTemplate jdbc;
  private final KeycloakClient keycloak;
  private final TransactionTemplate tx;

  public DemoWalletReset(NamedParameterJdbcTemplate jdbc, KeycloakClient keycloak,
      PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.keycloak = keycloak;
    this.tx = new TransactionTemplate(transactionManager);
  }

  @Scheduled(cron = "${demo.reset-cron:0 0 */6 * * *}")
  public void scheduledReset() {
    try {
      reset();
    } catch (RuntimeException e) {
      log.error("event=demo_reset_failed error={}", e.toString(), e);
    }
  }

  /** Deletes every demo wallet. Returns how many were deleted. */
  public int reset() {
    List<Map<String, Object>> users = jdbc.queryForList(
        "SELECT u.id, u.keycloak_sub FROM users u WHERE u.email LIKE :pattern",
        Map.of("pattern", "%@" + DEMO_EMAIL_DOMAIN));
    List<Long> userIds = users.stream().map(u -> ((Number) u.get("id")).longValue()).toList();
    List<String> subs = users.stream().map(u -> (String) u.get("keycloak_sub")).toList();

    tx.executeWithoutResult(status -> {
      LocalDateTime now = LocalDateTime.now();
      jdbc.update("""
          DELETE FROM payment_items WHERE payment_id IN (
            SELECT id FROM payments WHERE payer_account_id IS NULL AND expires_at < :now)""", Map.of("now", now));
      jdbc.update("DELETE FROM payments WHERE payer_account_id IS NULL AND expires_at < :now", Map.of("now", now));
      if (userIds.isEmpty()) {
        return;
      }
      List<Long> accountIds = jdbc.queryForList("SELECT id FROM accounts WHERE user_id IN (:users)",
          Map.of("users", userIds), Long.class);
      if (!accountIds.isEmpty()) {
        MapSqlParameterSource accounts = new MapSqlParameterSource("accounts", accountIds);
        jdbc.update("""
            UPDATE transactions SET counterparty_account_id = NULL
            WHERE counterparty_account_id IN (:accounts) AND account_id NOT IN (:accounts)""", accounts);
        jdbc.update("DELETE FROM transactions WHERE account_id IN (:accounts)", accounts);
        jdbc.update("""
            DELETE FROM payment_items WHERE payment_id IN (
              SELECT id FROM payments WHERE payer_account_id IN (:accounts))""", accounts);
        jdbc.update("DELETE FROM payments WHERE payer_account_id IN (:accounts)", accounts);
        jdbc.update("DELETE FROM cards WHERE account_id IN (:accounts)", accounts);
        jdbc.update("DELETE FROM accounts WHERE id IN (:accounts)", accounts);
      }
      MapSqlParameterSource ids = new MapSqlParameterSource("users", userIds);
      jdbc.update("DELETE FROM user_rol WHERE user_id IN (:users)", ids);
      jdbc.update("DELETE FROM users WHERE id IN (:users)", ids);
    });

    // Identities go last: if Keycloak is down the data is already gone and the leftovers cannot sign in to anything.
    if (!subs.isEmpty()) {
      String token = keycloak.getServiceAccountToken();
      for (String sub : subs) {
        try {
          keycloak.deleteUser(token, sub);
        } catch (RuntimeException e) {
          log.warn("event=demo_identity_not_deleted sub={} error={}", sub, e.getMessage());
        }
      }
    }
    log.info("event=demo_reset wallets={}", userIds.size());
    return userIds.size();
  }
}
