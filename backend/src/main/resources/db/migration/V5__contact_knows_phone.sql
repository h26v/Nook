-- Someone found by username keeps their phone number private. Whoever typed the number already knows it.
-- Every contact from before usernames was added by phone number.
ALTER TABLE contacts ADD COLUMN knows_phone BOOLEAN NOT NULL DEFAULT TRUE;
