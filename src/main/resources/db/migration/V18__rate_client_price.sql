alter table internal_rates add column client_economy numeric(14, 2);
alter table internal_rates add column client_standard numeric(14, 2);
alter table internal_rates add column client_premium numeric(14, 2);
alter table internal_rates add column client_price_captured boolean not null default false;
