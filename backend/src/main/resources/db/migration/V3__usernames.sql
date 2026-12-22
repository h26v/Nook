-- Public handle for adding friends without sharing a phone number. Always stored in lower case.
ALTER TABLE users ADD COLUMN username VARCHAR(20);

-- Accounts created before usernames existed get one made from their name ("Nguyễn Minh Anh" -> "nguyenminhanh"),
-- numbered when it is taken. The rules match Usernames.kt; the owner can change it in the app.
DO $$
DECLARE
    account   RECORD;
    base      TEXT;
    candidate TEXT;
    n         INT;
BEGIN
    FOR account IN SELECT id, name FROM users ORDER BY created_at, id LOOP
        -- NFD splits accents from their letters, so dropping everything but ASCII removes them. The letter đ has no accent form.
        base := regexp_replace(normalize(translate(account.name, 'Đđ', 'Dd'), NFD), '[^A-Za-z0-9]', '', 'g');
        base := left(regexp_replace(lower(base), '^[0-9]+', ''), 14);
        IF length(base) < 3 THEN
            base := 'user' || base;
        END IF;
        candidate := base;
        n := 1;
        WHILE EXISTS (SELECT 1 FROM users WHERE username = candidate) LOOP
            n := n + 1;
            candidate := base || n;
        END LOOP;
        UPDATE users SET username = candidate WHERE id = account.id;
    END LOOP;
END $$;

ALTER TABLE users ALTER COLUMN username SET NOT NULL;
ALTER TABLE users ADD CONSTRAINT users_username_key UNIQUE (username);
ALTER TABLE users ADD CONSTRAINT users_username_format CHECK (username ~ '^[a-z][a-z0-9_]{2,19}$');
