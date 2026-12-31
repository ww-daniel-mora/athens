-- The small picture of someone, which a directory gives. Another picture has another id.
CREATE TABLE account_photos (
    user_uid  TEXT PRIMARY KEY NOT NULL REFERENCES accounts(user_uid),
    photo_id  TEXT NOT NULL,
    jpeg      BLOB NOT NULL
);
