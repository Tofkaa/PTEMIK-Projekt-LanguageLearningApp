package com.languageapp.backend.dto.request;

import lombok.Data;
import lombok.ToString;

@Data
@ToString(onlyExplicitlyIncluded = true)
public class EmailChangeRequestDto {
    private String newEmail;
    private String currentPassword;
    private String secondFactorCode;
    public void setNewEmail(String value) {this.newEmail=com.languageapp.backend.security.IdentityKeys.email(value);}
}
