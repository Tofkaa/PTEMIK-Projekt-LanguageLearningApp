package com.languageapp.backend.security;

import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class IdentityKeysTest {
    @Test
    void emailPolicyDoesNotDependOnTheDefaultLocaleOrAlterPlusAndDots() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("i.name+tag@example.test", IdentityKeys.email(" I.Name+Tag@Example.TEST "));
        } finally {
            Locale.setDefault(previous);
        }
        assertNull(IdentityKeys.email(null));
    }

    @Test
    void inputDtosNormalizeBeforeBeanValidation() {
        var register = new RegisterRequest();
        register.setEmail(" A@Example.TEST ");
        var login = new LoginRequest();
        login.setEmail(" A@Example.TEST ");
        var change = new EmailChangeRequestDto();
        change.setNewEmail(" A@Example.TEST ");
        assertEquals("a@example.test", register.getEmail());
        assertEquals(register.getEmail(), login.getEmail());
        assertEquals(register.getEmail(), change.getNewEmail());
    }

    @Test
    void friendCodeRetriesCollisionAndIncludesSixRandomCharacters() {
        UserRepository users = mock(UserRepository.class);
        RandomGenerator random = mock(RandomGenerator.class);
        when(random.nextInt(anyInt())).thenReturn(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 1);
        when(users.existsByFriendCode("AAA-AAA")).thenReturn(true);
        assertEquals("BBB-BBB", IdentityKeys.friendCode(users, random));
        verify(users).existsByFriendCode("AAA-AAA");
        verify(users).existsByFriendCode("BBB-BBB");
    }

    @Test
    void tagRetriesCollisionAndExhaustionHasABoundedFailure() {
        UserRepository users = mock(UserRepository.class);
        RandomGenerator random = mock(RandomGenerator.class);
        when(random.nextInt(9000)).thenReturn(0, 1);
        when(users.existsByNameAndUserTag("Name", "1000")).thenReturn(true);
        assertEquals("1001", IdentityKeys.tag(users, "Name", random));
        reset(users);
        when(users.existsByNameAndUserTag(anyString(), anyString())).thenReturn(true);
        assertThrows(BadRequestException.class, () -> IdentityKeys.tag(users, "Name", random));
        verify(users, times(100)).existsByNameAndUserTag(eq("Name"), anyString());
    }

    @Test
    void friendCodeCollisionExhaustionDoesNotLoopForever() {
        UserRepository users = mock(UserRepository.class);
        RandomGenerator random = mock(RandomGenerator.class);
        when(users.existsByFriendCode(anyString())).thenReturn(true);
        assertThrows(BadRequestException.class, () -> IdentityKeys.friendCode(users, random));
        verify(users, times(100)).existsByFriendCode(anyString());
    }
}
