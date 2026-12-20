import unittest

from check_release import invalid_fields


class ReleaseRolesTest(unittest.TestCase):
    def test_build_argument_cannot_copy_a_secret(self):
        private = "x" * 44
        for field in ("FRONTEND_URL", "VITE_APP_SECURITY_EXERCISE_SALT"):
            self.assertIn(field, invalid_fields({field: "https://" + private, "SMTP_PASSWORD": private}))

    def test_release_roles(self):
        roles = {"DB_USER": "primary_owner", "APP_DB_USER": "svc_42", "MIGRATION_DB_USER": "ddl_42"}
        self.assertFalse(roles.keys() & set(invalid_fields(roles)))
        for field in roles:
            for value in ("", "postgres", "languageapp_user", "languageapp_runtime", "app_user",
                          "pg_reserved", "role-name", "x" * 64, "1role"):
                with self.subTest(field=field, value=value):
                    self.assertIn(field, invalid_fields({**roles, field: value}))
        roles["APP_DB_USER"] = roles["DB_USER"]
        self.assertTrue({"DB_USER", "APP_DB_USER"} <= set(invalid_fields(roles)))
        roles["MIGRATION_DB_USER"] = roles["APP_DB_USER"]
        self.assertTrue(roles.keys() <= set(invalid_fields(roles)))

    def test_migration_password_is_separate(self):
        value = "x" * 32
        errors = invalid_fields({"MIGRATION_DB_PASSWORD": value, "APP_DB_PASSWORD": value})
        self.assertIn("MIGRATION_DB_PASSWORD", errors)
        self.assertIn("APP_DB_PASSWORD", errors)
