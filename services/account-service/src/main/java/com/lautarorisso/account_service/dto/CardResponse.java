package com.lautarorisso.account_service.dto;

import com.lautarorisso.account_service.entity.CardType;

/** A card, showing only its last four digits. */
public record CardResponse(Long id, CardType type, String lastDigits) {
}
