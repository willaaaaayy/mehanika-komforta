alter table contract_works add column note varchar(500);

alter table client_contracts add column from_works boolean not null default false;
