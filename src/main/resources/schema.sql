-- 正。確定した変更を追記するだけの履歴。
CREATE TABLE IF NOT EXISTS journal (
    revision    integer PRIMARY KEY CHECK (revision > 0),
    request_id  text NOT NULL UNIQUE,
    command     jsonb NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT now()
);

CREATE OR REPLACE FUNCTION journal_is_append_only() RETURNS trigger LANGUAGE plpgsql AS
$$ BEGIN RAISE EXCEPTION 'journalは追記専用'; END $$;

CREATE OR REPLACE TRIGGER journal_no_rewrite BEFORE UPDATE OR DELETE OR TRUNCATE ON journal
    FOR EACH STATEMENT EXECUTE FUNCTION journal_is_append_only();

-- ここから下は派生物。journalからいつでも作り直せる。
CREATE TABLE IF NOT EXISTS leg_result (
    row_id     text PRIMARY KEY,
    race       text NOT NULL,
    bib        integer NOT NULL,
    leg        integer NOT NULL,
    decimeters integer NOT NULL,
    name       text NOT NULL,
    name_key   text NOT NULL,
    kana       text,
    grade      integer,
    team       text NOT NULL,
    area       text,
    status     text NOT NULL,
    time_ms    bigint,
    athlete_id text,
    page       integer NOT NULL,
    document   text NOT NULL,
    CHECK ((status = 'Finished') = (time_ms IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS leg_result_name ON leg_result (name_key);
CREATE INDEX IF NOT EXISTS leg_result_team ON leg_result (team);
CREATE TABLE IF NOT EXISTS projected (only_one boolean PRIMARY KEY DEFAULT true CHECK (only_one), revision integer NOT NULL);
