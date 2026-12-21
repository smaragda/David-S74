create table withdrawal (
    id uuid primary key,
    full_name varchar(120) not null,
    contract varchar(300) not null,
    email varchar(254) not null,
    submitted_at timestamptz not null,
    attempts integer not null default 0,
    next_attempt timestamptz not null,
    sent_at timestamptz,
    manual_confirmation boolean not null default false,
    order_id uuid references voucher_order(id),
    reviewed_by uuid references staff_user(id),
    note varchar(255),
    closed_at timestamptz
);
create index withdrawal_due on withdrawal(next_attempt) where sent_at is null;
create unique index withdrawal_open_order on withdrawal(order_id) where closed_at is null;
alter table voucher add column withdrawal_hold uuid references withdrawal(id);
create index audit_retention on audit_log(occurred_at);
