-- One row per Play promo code. `app` is the package the code unlocks.
CREATE TABLE IF NOT EXISTS codes (
  code       TEXT PRIMARY KEY,
  app        TEXT NOT NULL,
  expires    INTEGER NOT NULL,          -- ms since epoch; the promotion's end
  claimant   TEXT,                      -- SHA-256 of caller package + device id
  claimed_at INTEGER
);
-- One code per claimant per app, even under concurrent requests.
CREATE UNIQUE INDEX IF NOT EXISTS one_per_claimant ON codes (app, claimant) WHERE claimant IS NOT NULL;
CREATE INDEX IF NOT EXISTS unclaimed ON codes (app, expires) WHERE claimant IS NULL;
