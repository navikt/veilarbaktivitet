create index if not exists brukernotifikasjon_foedselsnummer_idx
    on brukernotifikasjon (foedselsnummer);

create index if not exists forhaandsorientering_aktor_id_idx
    on forhaandsorientering (aktor_id);
