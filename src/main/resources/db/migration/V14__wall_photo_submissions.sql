-- Photo Submissions: a climber's picture of a crag Wall, waiting for an admin to approve it.
-- An approved one becomes the wall's picture, credited to the climber in walls.image_credit.
CREATE TABLE wall_photo_submissions (
    id                  SERIAL PRIMARY KEY,
    wall_id             INT NOT NULL REFERENCES walls(id) ON DELETE CASCADE,
    user_id             INT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    -- R2 key under submissions/ (a re-encoded JPEG, so no EXIF/GPS). NULL once approved (copied to the wall) or rejected.
    photo_key           VARCHAR(512),
    status              VARCHAR(10) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'approved', 'rejected')),
    -- When the climber confirmed they took the photo and that it may be shown with their name.
    rights_confirmed_at TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at         TIMESTAMPTZ,
    reviewed_by         INT REFERENCES users(id) ON DELETE SET NULL,
    CHECK ((status = 'pending') = (photo_key IS NOT NULL))
);

-- One waiting photo per climber per wall.
CREATE UNIQUE INDEX uq_pending_photo_submission ON wall_photo_submissions (wall_id, user_id) WHERE status = 'pending';
CREATE INDEX idx_photo_submissions_pending ON wall_photo_submissions (created_at) WHERE status = 'pending';
CREATE INDEX idx_photo_submissions_user ON wall_photo_submissions (user_id);

-- Who took the wall's picture, shown as "Photo: <name>". NULL for pictures an admin uploaded directly.
ALTER TABLE walls ADD COLUMN image_credit VARCHAR(100);
