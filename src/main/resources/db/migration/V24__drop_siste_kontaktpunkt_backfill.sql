DROP TABLE IF EXISTS siste_kontaktpunkt_backfill;

DELETE FROM shedlock WHERE name = 'backfill_siste_kontaktpunkt';
