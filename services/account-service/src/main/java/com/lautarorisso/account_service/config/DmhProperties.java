package com.lautarorisso.account_service.config;

import java.util.List;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Merchants that may charge wallets. Each one authenticates with its own Keycloak client (client credentials), so
 * the token's {@code azp} claim says which merchant is calling.
 */
@ConfigurationProperties(prefix = "dmh")
public record DmhProperties(String checkoutUrl, List<Merchant> merchants) {

  public DmhProperties {
    checkoutUrl = checkoutUrl == null || checkoutUrl.isBlank() ? "http://localhost:4321/#pagar/" : checkoutUrl;
    merchants = merchants == null ? List.of() : List.copyOf(merchants);
  }

  public record Merchant(String code, String name, String clientId, String accountAlias, String webhookUrl,
      String webhookSecret) {

    public Merchant {
      if (webhookUrl != null && !webhookUrl.isBlank() && (webhookSecret == null || webhookSecret.isBlank())) {
        throw new IllegalStateException("Merchant '" + code + "' has a webhook URL but no webhook secret");
      }
    }
  }

  public Optional<Merchant> byClientId(String clientId) {
    return merchants.stream().filter(m -> m.clientId() != null && m.clientId().equals(clientId)).findFirst();
  }

  /** Settlement accounts are bound to merchants by alias, so those aliases must never move. */
  public boolean isMerchantAlias(String alias) {
    return alias != null && merchants.stream().anyMatch(m -> alias.equals(m.accountAlias()));
  }

  public Optional<Merchant> byCode(String code) {
    return merchants.stream().filter(m -> m.code().equals(code)).findFirst();
  }
}
