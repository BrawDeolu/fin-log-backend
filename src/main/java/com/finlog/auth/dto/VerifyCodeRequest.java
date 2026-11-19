package com.finlog.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyCodeRequest(
        @Email @NotBlank String email, @NotBlank @Pattern(regexp = "\\d{6}", message = "must be 6 digits") String code) {
}
