ALTER TABLE users
    ADD COLUMN hide_user_tag boolean NOT NULL DEFAULT false,
    ADD COLUMN hide_friend_code boolean NOT NULL DEFAULT false;
