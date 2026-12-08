CREATE TABLE siste_kontaktpunkt_backfill (
    aktor_id varchar(20) NOT NULL,
    oppfolgingsperiode_id varchar(36) NOT NULL,
    fullfort_tidspunkt timestamp NOT NULL DEFAULT current_timestamp,
    PRIMARY KEY (aktor_id, oppfolgingsperiode_id)
);
