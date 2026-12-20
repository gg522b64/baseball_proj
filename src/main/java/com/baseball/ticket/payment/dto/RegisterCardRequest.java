package com.baseball.ticket.payment.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.baseball.ticket.payment.CardBrand;

public record RegisterCardRequest(
        @NotBlank(message = "카드 별칭은 필수입니다.")
        @Size(max = 100, message = "카드 별칭은 100자 이하여야 합니다.")
        String alias,

        @NotBlank(message = "카드번호는 필수입니다.")
        @Pattern(regexp = "^[0-9]{16}$", message = "카드번호는 숫자 16자리여야 합니다.")
        String cardNumber,

        @NotNull(message = "유효기간은 필수입니다.")
        LocalDate expiresOn,

        @NotNull(message = "카드 브랜드는 필수입니다.")
        CardBrand brand
) {
}
