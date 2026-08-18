CREATE TABLE raw_entries (
  id SERIAL PRIMARY KEY,
  idempotency_key UUID NOT NULL UNIQUE,
  entry_type TEXT NOT NULL CHECK (entry_type IN ('food','workout','rest')),
  raw_text TEXT,
  logged_at TIMESTAMPTZ NOT NULL,
  synced_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  parse_status TEXT NOT NULL DEFAULT 'pending'
    CHECK (parse_status IN ('pending','parsed','failed')),
  parse_error TEXT
);

CREATE TABLE meals (
  id SERIAL PRIMARY KEY,
  raw_entry_id INT NOT NULL REFERENCES raw_entries(id),
  description TEXT,
  calories INT,
  protein_g NUMERIC,
  carbs_g NUMERIC,
  fat_g NUMERIC,
  logged_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE workouts (
  id SERIAL PRIMARY KEY,
  raw_entry_id INT NOT NULL REFERENCES raw_entries(id),
  exercise TEXT,
  sets INT,
  reps INT,
  weight_kg NUMERIC,
  duration_min NUMERIC,
  logged_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE daily_summary (
  date DATE PRIMARY KEY,
  total_calories INT,
  total_protein_g NUMERIC,
  workout_count INT,
  rest_day BOOLEAN NOT NULL DEFAULT FALSE,
  food_streak_day BOOLEAN,
  workout_streak_day BOOLEAN
);

CREATE TABLE streaks (
  id SERIAL PRIMARY KEY,
  streak_type TEXT NOT NULL UNIQUE CHECK (streak_type IN ('food','workout')),
  current_streak INT NOT NULL DEFAULT 0,
  longest_streak INT NOT NULL DEFAULT 0,
  last_logged_date DATE,
  consecutive_gap_days INT NOT NULL DEFAULT 0
);

INSERT INTO streaks (streak_type) VALUES ('food'), ('workout');
