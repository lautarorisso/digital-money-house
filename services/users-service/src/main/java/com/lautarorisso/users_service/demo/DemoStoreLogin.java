package com.lautarorisso.users_service.demo;

import com.lautarorisso.users_service.client.KeycloakClient;
import com.lautarorisso.users_service.dto.LoginResponse;
import com.lautarorisso.users_service.exception.ResourceNotFoundException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Public demo: "Admin" signs in as the store, Mostrador, whose wallet receives the sales. The store's user and
 * account are created by the migrations without an identity; the first admin login creates it in Keycloak and links
 * the user and the account to it. Every login sets a fresh random password, so there is no shared secret to leak.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "demo.enabled", havingValue = "true")
public class DemoStoreLogin {

  public static final String STORE_EMAIL = "tienda@mostrador.local";

  private static final SecureRandom RANDOM = new SecureRandom();

  private final NamedParameterJdbcTemplate jdbc;
  private final KeycloakClient keycloak;
  private final TransactionTemplate tx;

  public DemoStoreLogin(NamedParameterJdbcTemplate jdbc, KeycloakClient keycloak,
      PlatformTransactionManager transactionManager) {
    this.jdbc = jdbc;
    this.keycloak = keycloak;
    this.tx = new TransactionTemplate(transactionManager);
  }

  /** Synchronized: two admins signing in at once must not reset each other's password between reset and login. */
  public synchronized LoginResponse login() {
    Map<String, Object> store = jdbc.queryForList(
            "SELECT id, keycloak_sub, nombre, apellido FROM users WHERE email = :email", Map.of("email", STORE_EMAIL))
        .stream().findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("The store account is missing"));
    String currentSub = (String) store.get("keycloak_sub");
    String firstName = (String) store.get("nombre");
    String lastName = (String) store.get("apellido");
    String password = newPassword();
    String token = keycloak.getServiceAccountToken();

    String identity = keycloak.findUserIdByEmail(token, STORE_EMAIL).orElse(null);
    if (identity == null) {
      identity = keycloak.createUser(token, STORE_EMAIL, STORE_EMAIL, firstName, lastName, password);
      log.info("event=demo_store_identity_created");
    } else {
      keycloak.updateUser(token, identity, STORE_EMAIL, firstName, lastName, password);
    }
    if (!identity.equals(currentSub)) {
      link(currentSub, identity);
    }
    return keycloak.login(STORE_EMAIL, password);
  }

  /** The store's user and its wallet now belong to this Keycloak identity. */
  private void link(String oldSub, String newSub) {
    tx.executeWithoutResult(status -> {
      Map<String, String> params = Map.of("old", oldSub, "new", newSub);
      jdbc.update("UPDATE accounts SET owner_sub = :new WHERE owner_sub = :old", params);
      jdbc.update("UPDATE users SET keycloak_sub = :new WHERE keycloak_sub = :old", params);
    });
    log.info("event=demo_store_identity_linked");
  }

  private static String newPassword() {
    byte[] bytes = new byte[24];
    RANDOM.nextBytes(bytes);
    return "S" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
