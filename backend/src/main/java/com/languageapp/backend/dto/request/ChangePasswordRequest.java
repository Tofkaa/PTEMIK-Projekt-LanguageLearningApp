package com.languageapp.backend.dto.request;

import lombok.Data;
import lombok.ToString;

@Data
@ToString(onlyExplicitlyIncluded = true)
public class ChangePasswordRequest {
    private String currentPassword;
    private String newPassword;
    private String secondFactorCode;
}
