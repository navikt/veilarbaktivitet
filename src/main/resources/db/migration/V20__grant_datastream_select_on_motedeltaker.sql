DO
$$
    BEGIN
        IF (SELECT exists(SELECT rolname FROM pg_roles WHERE rolname = 'datastream'))
        THEN
            GRANT SELECT ON TABLE veilarbaktivitet.motedeltaker TO "datastream";
        END IF;
    END
$$;
