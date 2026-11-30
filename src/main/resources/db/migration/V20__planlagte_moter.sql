CREATE TABLE planlagte_moter (
    aktivitet_id bigint PRIMARY KEY,
    aktor_id varchar(20) NOT NULL,
    versjon bigint NOT NULL,
    til_dato timestamp NOT NULL,
    createdAt timestamp default current_timestamp not null
);

CREATE INDEX planlagte_moter_aktor_idx ON planlagte_moter (aktor_id);
