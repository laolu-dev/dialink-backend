-- Every access token carries the user's token_version (claim "tv"); a request is only
-- accepted while the two match (AccountStillValid, OPEN_QUESTIONS #15). Ending all of a
-- user's sessions (sign out everywhere, MFA reset, stolen refresh token detected) adds one,
-- so every access token issued before stops working at once.
ALTER TABLE users ADD COLUMN token_version int NOT NULL DEFAULT 0;
