-- Tracks each successful Sheets export so the server can tell, on startup,
-- whether today's scheduled export was missed (laptop asleep/off through
-- the cron fire time) and needs a catch-up run.
CREATE TABLE export_runs (
  id SERIAL PRIMARY KEY,
  ran_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
