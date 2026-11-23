package com.languageapp.backend.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UserRoleSchemaTest {
    @Test
    void acceptsOnlyTheKnownLegacyAndCurrentEnumChecks() {
        assertTrue(UserRoleSchema.legacyDefinition(
                "CHECK (((role)::text = ANY ((ARRAY['STUDENT'::character varying, 'TEACHER'::character varying, " +
                        "'ADMIN'::character varying])::text[])))"));
        assertFalse(UserRoleSchema.legacyDefinition(
                "CHECK ((role)::text = ANY (ARRAY['ADMIN'::text,'DELETED'::text,'STUDENT'::text,'TEACHER'::text]))"));
    }

    @Test
    void refusesCustomPredicatesOrAdditionalValuesRatherThanDroppingThem() {
        for (String definition : java.util.List.of("CHECK (role in ('ADMIN','STUDENT','TEACHER') and role<>'ADMIN')",
                "CHECK (role::text=ANY(ARRAY['ADMIN','STUDENT','TEACHER','OWNER']))", "CHECK (role is not null)"))
            assertThrows(IllegalStateException.class, () -> UserRoleSchema.legacyDefinition(definition));
    }
}
