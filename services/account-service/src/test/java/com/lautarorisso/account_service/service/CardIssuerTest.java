package com.lautarorisso.account_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class CardIssuerTest {

  @Test
  void detectsTheNetworkFromTheRealPrefixRules() {
    assertEquals("Visa", CardIssuer.detect("4111111111111111").brand());
    assertEquals("Mastercard", CardIssuer.detect("5500000000000004").brand());
    assertEquals("Mastercard", CardIssuer.detect("2221000000000009").brand());
    assertEquals("American Express", CardIssuer.detect("378282246310005").brand());
    assertEquals("Naranja", CardIssuer.detect("5895620000000002").brand());
    assertEquals("Cabal", CardIssuer.detect("6042010000000000").brand());
    assertEquals("Maestro", CardIssuer.detect("5018000000000000").brand());
    assertNull(CardIssuer.detect("9999000000000000").brand());
  }

  @Test
  void findsTheBankOnlyForTheDemoBins() {
    assertEquals("Banco Galicia", CardIssuer.detect("4507 9900 0000 0000").bank());
    assertEquals("Banco Macro", CardIssuer.detect("5301070000000000").bank());
    assertNull(CardIssuer.detect("4111111111111111").bank());
  }
}
