CREATE TABLE planlagte_moter (
    aktivitet_id bigint PRIMARY KEY,
    aktor_id varchar(20) NOT NULL,
    versjon bigint NOT NULL,
    fra_dato timestamp NOT NULL,
    created_at timestamp default current_timestamp not null,
    updated_at timestamp default current_timestamp not null,
    CONSTRAINT fk_aktivitet
        FOREIGN KEY (aktivitet_id, versjon)
        REFERENCES aktivitet (aktivitet_id, versjon)
);

CREATE INDEX planlagte_moter_aktor_idx ON planlagte_moter (aktor_id);
CREATE INDEX planlagte_moter_fra_dato_idx ON planlagte_moter (fra_dato);
