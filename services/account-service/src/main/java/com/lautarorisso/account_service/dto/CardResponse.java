package com.lautarorisso.account_service.dto;

import com.lautarorisso.account_service.entity.CardType;

/** A card, showing only its last four digits, its network and (for the demo BINs) its bank. */
public record CardResponse(Long id, CardType type, String lastDigits, String brand, String bank) {
}
