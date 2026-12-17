ALTER TABLE motedeltaker ADD COLUMN nav_ident text;

ALTER TABLE motedeltaker ADD CONSTRAINT motedeltaker_nav_ident_veileder_check
    CHECK (nav_ident IS NULL OR 'VEILEDER' = ANY(string_to_array(roller, ',')));
