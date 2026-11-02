package com.languageapp.backend.dto.request;

import lombok.Data;

@Data
public class EmailChangeRequestDto {
    private String newEmail;
    private String currentPassword;
    public void setNewEmail(String value) {this.newEmail=com.languageapp.backend.security.IdentityKeys.email(value);}
}