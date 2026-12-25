create table task
(
    id                 varchar collate "C" not null,
    priority           integer not null,
    group_id           varchar collate "C",
    class              varchar collate "C" not null,
    simple_type        varchar collate "C" not null,
    payload            varchar collate "C" not null,
    owner              varchar collate "C",
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    primary key (id)
);

create index idx__tasks__owner_group_id on task (owner, group_id);
create index idx__tasks__queue_poll on task (owner, priority desc, last_modified_date);
create index idx__tasks__simple_type on task (simple_type);
