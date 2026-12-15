alter table client_contracts add column cancelled boolean not null default false;
alter table client_contracts add column cancel_reason varchar(500);

alter table expenses add column cancelled boolean not null default false;
alter table expenses add column cancel_reason varchar(500);

alter table client_events add column was_text varchar(500);
alter table client_events add column became_text varchar(500);
