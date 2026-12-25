create table spring_session
(
    primary_id            varchar collate "C" not null,
    session_id            varchar collate "C" not null,
    creation_time         bigint not null,
    last_access_time      bigint not null,
    max_inactive_interval bigint not null,
    expiry_time           bigint not null,
    principal_name        varchar collate "C",
    primary key (primary_id)
);

create table spring_session_attributes
(
    session_primary_id varchar collate "C" not null,
    attribute_name     varchar collate "C" not null,
    attribute_bytes    bytea not null,
    primary key (session_primary_id, attribute_name),
    foreign key (session_primary_id) references spring_session (primary_id) on delete cascade
);

create unique index spring_session_ix1 on spring_session (session_id);
create index spring_session_ix2 on spring_session (expiry_time);
create index spring_session_ix3 on spring_session (principal_name);
