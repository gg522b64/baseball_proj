-- Phase 2: Partial unique indexes and supporting query indexes

-- Active reservation uniqueness: max 1 active (HELD/CONFIRMED) per user per game, and per game_seat
CREATE UNIQUE INDEX uq_reservations_active_user_game
    ON reservations (user_id, game_id)
    WHERE status IN ('HELD', 'CONFIRMED');

CREATE UNIQUE INDEX uq_reservations_active_game_seat
    ON reservations (game_seat_id)
    WHERE status IN ('HELD', 'CONFIRMED');

-- Supporting indexes for domain queries and background jobs
CREATE INDEX idx_games_home_team_starts_at
    ON games (home_team_id, starts_at);

CREATE INDEX idx_gsp_section_game
    ON game_section_prices (section_id, game_id);

CREATE INDEX idx_game_seats_game_section
    ON game_seats (game_id, section_id);

CREATE INDEX idx_reservations_user_created
    ON reservations (user_id, created_at DESC);

CREATE INDEX idx_reservations_held_expiry
    ON reservations (hold_expires_at, id)
    WHERE status = 'HELD';

CREATE INDEX idx_outbox_events_pending
    ON outbox_events (next_attempt_at, created_at, id)
    WHERE publish_status = 'PENDING';

CREATE INDEX idx_notifications_user_newest
    ON notifications (user_id, created_at DESC, id DESC);

CREATE INDEX idx_idempotency_keys_expires_at
    ON idempotency_keys (expires_at)
    WHERE expires_at IS NOT NULL;
