package com.nextbank.transfer.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Money on the wire. The amount is a decimal STRING so no client ever round-trips it through a float. */
@Schema(description = "Monetary amount; amount is a decimal string, never a JSON number")
public record MoneyDto(
        @Schema(example = "100.00") @NotBlank @Pattern(regexp = "^-?\\d{1,15}(\\.\\d{1,10})?$",
                message = "must be a plain decimal such as 10.50") String amount,
        @Schema(example = "EUR") @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO 4217 code")
        String currency) {}
