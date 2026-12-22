-- The stack trace translated with the source maps of the release: one entry per frame of the
-- payload, null where a frame could not be translated. The payload itself is never changed.
ALTER TABLE events ADD COLUMN original_frames JSONB;
