package com.lautarorisso.users_service.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lautarorisso.users_service.client.AccountClient;
import com.lautarorisso.users_service.client.KeycloakClient;
import com.lautarorisso.users_service.dto.LoginResponse;
import java.util.Optional;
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

/** "Admin" in the demo is the store: its user and wallet get linked to a Keycloak identity on first login. */
@Testcontainers
@SpringBootTest(properties = {
    "demo.enabled=true",
    "eureka.client.enabled=false",
    "spring.cloud.discovery.enabled=false",
    "MYSQL_DATABASE=test", "MYSQL_USER=test", "MYSQL_PASSWORD=test", "KEYCLOAK_REALM=test",
    "KEYCLOAK_BASE_URL=http://localhost", "KEYCLOAK_BACKEND_CLIENT_ID=b", "KEYCLOAK_BACKEND_CLIENT_SECRET=s",
    "KEYCLOAK_FRONTEND_CLIENT_ID=f", "spring.jpa.show-sql=false"
})
class DemoStoreLoginTest {

  @Container
  @ServiceConnection
  static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

  @MockitoBean KeycloakClient keycloak;
  @MockitoBean AccountClient accountClient;
  @MockitoBean JwtDecoder jwtDecoder;

  @Autowired DemoStoreLogin storeLogin;
  @Autowired JdbcTemplate jdbc;

  @Test
  void firstLoginCreatesAndLinksTheIdentityLaterOnesOnlyResetThePassword() {
    LoginResponse tokens = new LoginResponse("access", "refresh", "bearer", 300);
    when(keycloak.getServiceAccountToken()).thenReturn("token");
    when(keycloak.findUserIdByEmail("token", DemoStoreLogin.STORE_EMAIL)).thenReturn(Optional.empty());
    when(keycloak.createUser(eq("token"), eq(DemoStoreLogin.STORE_EMAIL), eq(DemoStoreLogin.STORE_EMAIL),
        anyString(), anyString(), anyString())).thenReturn("kc-store-1");
    when(keycloak.login(eq(DemoStoreLogin.STORE_EMAIL), anyString())).thenReturn(tokens);

    assertEquals(tokens, storeLogin.login());

    assertEquals("kc-store-1", jdbc.queryForObject(
        "SELECT owner_sub FROM accounts WHERE alias = 'mostrador.tienda.online'", String.class));
    assertEquals("kc-store-1", jdbc.queryForObject(
        "SELECT keycloak_sub FROM users WHERE email = ?", String.class, DemoStoreLogin.STORE_EMAIL));

    when(keycloak.findUserIdByEmail("token", DemoStoreLogin.STORE_EMAIL)).thenReturn(Optional.of("kc-store-1"));
    storeLogin.login();

    verify(keycloak).updateUser(eq("token"), eq("kc-store-1"), eq(DemoStoreLogin.STORE_EMAIL), anyString(),
        anyString(), anyString());
    verify(keycloak, never()).deleteUser(anyString(), anyString());
  }
}
