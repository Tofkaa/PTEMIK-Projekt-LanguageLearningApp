import unittest

from check_release import invalid_fields


class ReleaseRolesTest(unittest.TestCase):
    def test_release_roles(self):
        roles = {"DB_USER": "primary_owner", "APP_DB_USER": "svc_42"}
        self.assertFalse(roles.keys() & set(invalid_fields(roles)))
        for field in roles:
            for value in ("", "postgres", "languageapp_user", "languageapp_runtime", "app_user",
                          "pg_reserved", "role-name", "x" * 64, "1role"):
                with self.subTest(field=field, value=value):
                    self.assertIn(field, invalid_fields({**roles, field: value}))
        roles["APP_DB_USER"] = roles["DB_USER"]
        self.assertTrue(roles.keys() <= set(invalid_fields(roles)))
