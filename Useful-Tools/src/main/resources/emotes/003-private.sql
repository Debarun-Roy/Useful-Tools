CREATE TABLE emote_user_entry (
 id TEXT PRIMARY KEY NOT NULL,
 owner_id TEXT COLLATE BINARY NOT NULL REFERENCES user_table(username),
 name TEXT NOT NULL,
 value TEXT COLLATE BINARY NOT NULL,
 value_hash TEXT NOT NULL CHECK(length(value_hash)=64 AND value_hash NOT GLOB '*[^0-9a-f]*'),
 kind TEXT NOT NULL CHECK(kind IN ('ascii','kaomoji','symbol','emoji')),
 category_id TEXT NOT NULL CHECK(category_id IN ('happy','wink','playful','sad','surprised','neutral','confused','angry','cool','affection','sleepy','embarrassed','actions','animals','hearts','stars','arrows','math','music','marks','shapes','decorative','custom')),
 tags_json TEXT NOT NULL,
 created_at TEXT NOT NULL,
 updated_at TEXT NOT NULL,
 revision INTEGER NOT NULL CHECK(typeof(revision)='integer' AND revision BETWEEN 1 AND 2147483647),
 UNIQUE(owner_id,value_hash)
);
-- statement
CREATE INDEX emote_private_owner_updated ON emote_user_entry(owner_id,updated_at DESC,id ASC);
