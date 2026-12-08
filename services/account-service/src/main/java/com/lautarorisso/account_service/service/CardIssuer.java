package com.lautarorisso.account_service.service;

import java.util.Map;

/**
 * Card network from the number's prefix (real rules), and the issuing bank from a small table of BINs made up for
 * the demo. A real bank lookup needs a commercial BIN database; these six-digit prefixes are only for trying it out.
 */
public final class CardIssuer {

  public record Issuer(String brand, String bank) {
  }

  /** Demo BINs: invented for this project, not the banks' real ranges. */
  public static final Map<String, String> DEMO_BANKS = Map.ofEntries(
      Map.entry("450799", "Banco Galicia"),
      Map.entry("454631", "Banco Santander"),
      Map.entry("451761", "Banco Nación"),
      Map.entry("476520", "BBVA"),
      Map.entry("530107", "Banco Macro"),
      Map.entry("517562", "Banco Ciudad"),
      Map.entry("545454", "Banco Patagonia"),
      Map.entry("589562", "Naranja X"),
      Map.entry("589657", "Banco Credicoop"),
      Map.entry("377798", "American Express"));

  private CardIssuer() {
  }

  public static Issuer detect(String number) {
    String digits = number == null ? "" : number.replaceAll("\\D", "");
    String bank = digits.length() >= 6 ? DEMO_BANKS.get(digits.substring(0, 6)) : null;
    return new Issuer(brand(digits), bank);
  }

  static String brand(String digits) {
    if (digits.startsWith("589562")) {
      return "Naranja";
    }
    if (digits.startsWith("589657") || prefixBetween(digits, 6, 604201, 604400)) {
      return "Cabal";
    }
    if (digits.startsWith("34") || digits.startsWith("37")) {
      return "American Express";
    }
    if (digits.startsWith("4")) {
      return "Visa";
    }
    if (prefixBetween(digits, 2, 51, 55) || prefixBetween(digits, 4, 2221, 2720)) {
      return "Mastercard";
    }
    if (digits.startsWith("50") || prefixBetween(digits, 2, 56, 69)) {
      return "Maestro";
    }
    return null;
  }

  private static boolean prefixBetween(String digits, int length, int from, int to) {
    if (digits.length() < length) {
      return false;
    }
    int prefix = Integer.parseInt(digits.substring(0, length));
    return prefix >= from && prefix <= to;
  }
}
