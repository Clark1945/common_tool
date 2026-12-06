CREATE TABLE IF NOT EXISTS train_timetable (
    train_date   date  NOT NULL,
    train_no     text  NOT NULL,
    train_type   text  NOT NULL,
    start_station text NOT NULL,
    end_station  text  NOT NULL,
    depart_time  text  NOT NULL,           -- 起站發車 HH:MM，排序用
    stops        jsonb NOT NULL,           -- [{seq,station,arr,dep}]
    PRIMARY KEY (train_date, train_no)
);

CREATE TABLE IF NOT EXISTS train_delay (
    train_date  date        NOT NULL,
    train_no    text        NOT NULL,
    delay_min   int         NOT NULL,      -- 誤點分鐘，0 = 準點
    fetched_at  timestamptz NOT NULL,
    PRIMARY KEY (train_date, train_no)
);

CREATE TABLE IF NOT EXISTS fetch_log (
    id          bigserial PRIMARY KEY,
    fetched_at  timestamptz NOT NULL DEFAULT now(),
    ok          boolean     NOT NULL,
    timetable_n int         NOT NULL DEFAULT 0,
    delay_n     int         NOT NULL DEFAULT 0,
    message     text        NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS station (
    name       text PRIMARY KEY,
    station_id text NOT NULL,
    county     text NOT NULL            -- 縣市，由站址取前三個字
);
