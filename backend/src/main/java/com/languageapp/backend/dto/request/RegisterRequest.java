package com.languageapp.backend.dto.request;

import com.languageapp.backend.enums.Role;
import jakarta.validation.constraints.*;
import lombok.Data;

@Data
public class RegisterRequest {

    @NotBlank(message = "Name can not be empty!")
    private String name;

    @NotBlank(message = "The email can not be empty!")
    @Email(message = "Invalid email format!")
    private String email;

    @NotBlank(message = "The password can not be empty!")
    private String password;
    private String preferredDifficulty;

    @NotNull(message = "Role must be specified")
    private Role role;

    private java.util.UUID courseId;
    private String courseCode;

    @NotNull(message = "Az ÁSZF elfogadása kötelező!")
    @AssertTrue(message = "Az ÁSZF elfogadása kötelező!")
    private Boolean acceptTerms;
    public void setEmail(String value) {
        this.email=com.languageapp.backend.security.IdentityKeys.email(value);
    }
}
