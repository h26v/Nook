-- Groups have a photo, and an owner who may remove members. Until now that was the person who created the group;
-- ownership moves on when the owner leaves.
ALTER TABLE conversations ADD COLUMN avatar_url TEXT;
ALTER TABLE conversations ADD COLUMN owner_id UUID REFERENCES users (id);
UPDATE conversations SET owner_id = created_by WHERE is_group;
