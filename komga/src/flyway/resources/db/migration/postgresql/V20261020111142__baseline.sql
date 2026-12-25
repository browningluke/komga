-- PostgreSQL equivalent of all the SQLite migrations up to the same version.
-- Subsequent SQLite migrations need an equivalent with the same version here, see SchemaParityTest.
-- The order of columns must be the same as SQLite.

-- Same collations as SqliteUdfDataSource. Text columns are either "C" (same as the SQLite default), or collation_unicode_3 when they are used for sorting.
create collation collation_unicode_1 (provider = icu, locale = 'und-u-kk-true-ks-level1', deterministic = false);
create collation collation_unicode_3 (provider = icu, locale = 'und-u-kk-true-ks-level3');
create collation nocase (provider = icu, locale = 'und-u-ks-level2', deterministic = false);

-- Same behaviour as StringUtils.stripAccents
create function udf_strip_accents(text) returns text
    language sql immutable strict parallel safe
return translate(regexp_replace(normalize($1, NFKD), '[\u0300-\u036F]+', '', 'g'), 'ĐđŁłŦŧƗɄɨʉᵻᵾᶤᶧᶶ', 'DdLlTtIUiuIUiIu');

create table library
(
    id                                    varchar collate "C" not null,
    created_date                          timestamp not null default (now() at time zone 'utc'),
    last_modified_date                    timestamp not null default (now() at time zone 'utc'),
    name                                  varchar collate "C" not null,
    root                                  varchar collate "C" not null,
    import_comicinfo_book                 boolean not null default true,
    import_comicinfo_series               boolean not null default true,
    import_comicinfo_collection           boolean not null default true,
    import_epub_book                      boolean not null default true,
    import_epub_series                    boolean not null default true,
    scan_force_modified_time              boolean not null default false,
    scan_startup                          boolean not null default false,
    import_local_artwork                  boolean not null default true,
    import_comicinfo_readlist             boolean not null default true,
    import_barcode_isbn                   boolean not null default true,
    convert_to_cbz                        boolean not null default false,
    repair_extensions                     boolean not null default false,
    empty_trash_after_scan                boolean not null default false,
    import_mylar_series                   boolean not null default true,
    series_cover                          varchar collate "C" not null default 'FIRST',
    unavailable_date                      timestamp,
    hash_files                            boolean not null default true,
    hash_pages                            boolean not null default false,
    analyze_dimensions                    boolean not null default true,
    import_comicinfo_series_append_volume boolean not null default true,
    oneshots_directory                    varchar collate "C",
    scan_cbx                              boolean not null default true,
    scan_pdf                              boolean not null default true,
    scan_epub                             boolean not null default true,
    scan_interval                         varchar collate "C" not null default 'EVERY_6H',
    hash_koreader                         boolean not null default false,
    primary key (id)
);

create table series
(
    id                 varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    file_last_modified timestamp not null,
    name               varchar collate collation_unicode_3 not null,
    url                varchar collate "C" not null,
    library_id         varchar collate "C" not null,
    book_count         integer not null default 0,
    deleted_date       timestamp,
    oneshot            boolean not null default false,
    primary key (id),
    foreign key (library_id) references library (id)
);

create table series_metadata
(
    created_date           timestamp not null default (now() at time zone 'utc'),
    last_modified_date     timestamp not null default (now() at time zone 'utc'),
    status                 varchar collate "C" not null,
    status_lock            boolean not null default false,
    title                  varchar collate collation_unicode_3 not null,
    title_lock             boolean not null default false,
    title_sort             varchar collate collation_unicode_3 not null,
    title_sort_lock        boolean not null default false,
    series_id              varchar collate "C" not null,
    publisher              varchar collate collation_unicode_3 not null default '',
    publisher_lock         boolean not null default false,
    reading_direction      varchar collate "C",
    reading_direction_lock boolean not null default false,
    age_rating             integer,
    age_rating_lock        boolean not null default false,
    summary                varchar collate "C" not null default '',
    summary_lock           boolean not null default false,
    language               varchar collate collation_unicode_3 not null default '',
    language_lock          boolean not null default false,
    genres_lock            boolean not null default false,
    tags_lock              boolean not null default false,
    total_book_count       integer,
    total_book_count_lock  boolean not null default false,
    sharing_labels_lock    boolean not null default false,
    links_lock             boolean not null default false,
    alternate_titles_lock  boolean not null default false,
    primary key (series_id),
    foreign key (series_id) references series (id)
);

create table book
(
    id                 varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    file_last_modified timestamp not null,
    name               varchar collate collation_unicode_3 not null,
    url                varchar collate "C" not null,
    series_id          varchar collate "C" not null,
    file_size          bigint not null default 0,
    number             integer not null default 0,
    library_id         varchar collate "C" not null,
    file_hash          varchar collate "C" not null default '',
    deleted_date       timestamp,
    oneshot            boolean not null default false,
    file_hash_koreader varchar collate "C" not null default '',
    primary key (id),
    foreign key (library_id) references library (id),
    foreign key (series_id) references series (id)
);

create table media_page
(
    file_name  varchar collate "C" not null,
    media_type varchar collate "C" not null,
    number     integer not null,
    book_id    varchar collate "C" not null,
    width      integer,
    height     integer,
    file_hash  varchar collate "C" not null default '',
    file_size  bigint,
    primary key (book_id, number),
    foreign key (book_id) references book (id)
);

create table media_file
(
    file_name  varchar collate "C" not null,
    book_id    varchar collate "C" not null,
    media_type varchar collate "C",
    sub_type   varchar collate "C",
    file_size  bigint,
    foreign key (book_id) references book (id)
);

create table book_metadata_author
(
    name    varchar collate collation_unicode_3 not null,
    role    varchar collate "C" not null,
    book_id varchar collate "C" not null,
    foreign key (book_id) references book (id)
);

create table collection
(
    id                 varchar collate "C" not null,
    name               varchar collate collation_unicode_3 not null,
    ordered            boolean not null default false,
    series_count       integer not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    primary key (id)
);

create table collection_series
(
    collection_id varchar collate "C" not null,
    series_id     varchar collate "C" not null,
    number        integer not null,
    primary key (collection_id, series_id),
    foreign key (collection_id) references collection (id),
    foreign key (series_id) references series (id)
);

create table thumbnail_book
(
    id                 varchar collate "C" not null,
    thumbnail          bytea,
    url                varchar collate "C",
    selected           boolean not null default false,
    type               varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    book_id            varchar collate "C" not null,
    width              integer not null default 0,
    height             integer not null default 0,
    media_type         varchar collate "C" not null default '',
    file_size          bigint not null default 0,
    primary key (id),
    foreign key (book_id) references book (id)
);

create table media
(
    media_type             varchar collate "C",
    status                 varchar collate "C" not null,
    created_date           timestamp not null default (now() at time zone 'utc'),
    last_modified_date     timestamp not null default (now() at time zone 'utc'),
    comment                varchar collate "C",
    book_id                varchar collate "C" not null,
    page_count             integer not null default 0,
    extension_class        varchar collate "C",
    _unused                varchar collate "C",
    extension_value_blob   bytea,
    epub_divina_compatible boolean not null default false,
    epub_is_kepub          boolean not null default false,
    primary key (book_id),
    foreign key (book_id) references book (id)
);

create table readlist
(
    id                 varchar collate "C" not null,
    name               varchar collate collation_unicode_3 not null,
    book_count         integer not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    summary            varchar collate "C" not null default '',
    ordered            boolean not null default true,
    primary key (id)
);

create table readlist_book
(
    readlist_id varchar collate "C" not null,
    book_id     varchar collate "C" not null,
    number      integer not null,
    primary key (readlist_id, book_id),
    foreign key (readlist_id) references readlist (id),
    foreign key (book_id) references book (id)
);

create table series_metadata_genre
(
    genre     varchar collate collation_unicode_3 not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table series_metadata_tag
(
    tag       varchar collate collation_unicode_3 not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table book_metadata_tag
(
    tag     varchar collate collation_unicode_3 not null,
    book_id varchar collate "C" not null,
    foreign key (book_id) references book (id)
);

create table book_metadata
(
    created_date          timestamp not null default (now() at time zone 'utc'),
    last_modified_date    timestamp not null default (now() at time zone 'utc'),
    number                varchar collate "C" not null,
    number_lock           boolean not null default false,
    number_sort           real not null,
    number_sort_lock      boolean not null default false,
    release_date          date,
    release_date_lock     boolean not null default false,
    summary               varchar collate "C" not null default '',
    summary_lock          boolean not null default false,
    title                 varchar collate collation_unicode_3 not null,
    title_lock            boolean not null default false,
    authors_lock          boolean not null default false,
    tags_lock             boolean not null default false,
    book_id               varchar collate "C" not null,
    isbn                  varchar collate "C" not null default '',
    isbn_lock             boolean not null default false,
    links_lock            boolean not null default false,
    notable_entities_lock boolean not null default false,
    primary key (book_id),
    foreign key (book_id) references book (id)
);

create table book_metadata_aggregation
(
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    release_date       date,
    summary            varchar collate "C" not null default '',
    summary_number     varchar collate "C" not null default '',
    series_id          varchar collate "C" not null,
    primary key (series_id),
    foreign key (series_id) references series (id)
);

create table book_metadata_aggregation_author
(
    name      varchar collate collation_unicode_3 not null,
    role      varchar collate "C" not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table sidecar
(
    url                varchar collate "C" not null,
    parent_url         varchar collate "C" not null,
    last_modified_time timestamp not null,
    library_id         varchar collate "C" not null,
    primary key (url)
);

create table book_metadata_aggregation_tag
(
    tag       varchar collate collation_unicode_3 not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table thumbnail_series
(
    id                 varchar collate "C" not null,
    url                varchar collate "C",
    selected           boolean not null default false,
    thumbnail          bytea,
    type               varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    series_id          varchar collate "C" not null,
    width              integer not null default 0,
    height             integer not null default 0,
    media_type         varchar collate "C" not null default '',
    file_size          bigint not null default 0,
    primary key (id),
    foreign key (series_id) references series (id)
);

create table thumbnail_collection
(
    id                 varchar collate "C" not null,
    selected           boolean not null default false,
    thumbnail          bytea not null,
    type               varchar collate "C" not null,
    collection_id      varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    width              integer not null default 0,
    height             integer not null default 0,
    media_type         varchar collate "C" not null default '',
    file_size          bigint not null default 0,
    primary key (id),
    foreign key (collection_id) references collection (id)
);

create table thumbnail_readlist
(
    id                 varchar collate "C" not null,
    selected           boolean not null default false,
    thumbnail          bytea not null,
    type               varchar collate "C" not null,
    readlist_id        varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    width              integer not null default 0,
    height             integer not null default 0,
    media_type         varchar collate "C" not null default '',
    file_size          bigint not null default 0,
    primary key (id),
    foreign key (readlist_id) references readlist (id)
);

create table book_metadata_link
(
    label   varchar collate "C" not null,
    url     varchar collate "C" not null,
    book_id varchar collate "C" not null,
    foreign key (book_id) references book (id)
);

create table historical_event
(
    id        varchar collate "C" not null,
    type      varchar collate "C" not null,
    book_id   varchar collate "C",
    series_id varchar collate "C",
    timestamp timestamp not null default (now() at time zone 'utc'),
    primary key (id)
);

create table historical_event_properties
(
    id    varchar collate "C" not null,
    key   varchar collate "C" not null,
    value varchar collate "C" not null,
    primary key (id, key),
    foreign key (id) references historical_event (id)
);

create table series_metadata_sharing
(
    label     varchar collate collation_unicode_3 not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table series_metadata_link
(
    label     varchar collate "C" not null,
    url       varchar collate "C" not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table series_metadata_alternate_title
(
    label     varchar collate "C" not null,
    title     varchar collate "C" not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create table page_hash
(
    hash               varchar collate "C" not null,
    size               bigint,
    action             varchar collate "C" not null,
    delete_count       integer not null default 0,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    primary key (hash)
);

create table page_hash_thumbnail
(
    hash      varchar collate "C" not null,
    thumbnail bytea not null,
    primary key (hash)
);

create table library_exclusions
(
    library_id varchar collate "C" not null,
    exclusion  varchar collate "C" not null,
    primary key (library_id, exclusion),
    foreign key (library_id) references library (id)
);

create table server_settings
(
    key   varchar collate "C" not null,
    value varchar collate "C",
    primary key (key)
);

create table "user"
(
    id                         varchar collate "C" not null,
    created_date               timestamp not null default (now() at time zone 'utc'),
    last_modified_date         timestamp not null default (now() at time zone 'utc'),
    email                      varchar collate "C" not null,
    password                   varchar collate "C" not null,
    shared_all_libraries       boolean not null default true,
    age_restriction            integer,
    age_restriction_allow_only boolean,
    primary key (id),
    unique (email)
);

create table user_library_sharing
(
    user_id    varchar collate "C" not null,
    library_id varchar collate "C" not null,
    primary key (user_id, library_id),
    foreign key (user_id) references "user" (id),
    foreign key (library_id) references library (id)
);

create table read_progress_series
(
    series_id             varchar collate "C" not null,
    user_id               varchar collate "C" not null,
    read_count            integer not null,
    in_progress_count     integer not null,
    most_recent_read_date timestamp,
    last_modified_date    timestamp,
    primary key (series_id, user_id),
    foreign key (series_id) references series (id),
    foreign key (user_id) references "user" (id)
);

create table authentication_activity
(
    user_id         varchar collate "C",
    email           varchar collate "C",
    ip              varchar collate "C",
    user_agent      varchar collate "C",
    success         boolean not null,
    error           varchar collate "C",
    date_time       timestamp not null default (now() at time zone 'utc'),
    source          varchar collate "C",
    api_key_id      varchar collate "C",
    api_key_comment varchar collate "C",
    foreign key (user_id) references "user" (id)
);

create table read_progress
(
    book_id            varchar collate "C" not null,
    user_id            varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    page               integer not null,
    completed          boolean not null,
    read_date          timestamp default (now() at time zone 'utc'),
    device_id          varchar collate "C" default '',
    device_name        varchar collate "C" default '',
    locator            bytea,
    primary key (book_id, user_id),
    foreign key (book_id) references book (id),
    foreign key (user_id) references "user" (id)
);

create table user_sharing
(
    label   varchar collate "C" not null,
    allow   boolean not null,
    user_id varchar collate "C" not null,
    primary key (label, allow, user_id),
    foreign key (user_id) references "user" (id)
);

create table announcements_read
(
    user_id         varchar collate "C" not null,
    announcement_id varchar collate "C" not null,
    primary key (user_id, announcement_id),
    foreign key (user_id) references "user" (id)
);

create table user_api_key
(
    id                 varchar collate "C" not null,
    user_id            varchar collate "C" not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    api_key            varchar collate "C" not null,
    comment            varchar collate "C" not null,
    primary key (id),
    unique (api_key),
    foreign key (user_id) references "user" (id)
);

create table sync_point
(
    id           varchar collate "C" not null,
    created_date timestamp not null default (now() at time zone 'utc'),
    user_id      varchar collate "C" not null,
    api_key_id   varchar collate "C",
    primary key (id),
    foreign key (user_id) references "user" (id)
);

create table sync_point_book_removed_synced
(
    sync_point_id varchar collate "C" not null,
    book_id       varchar collate "C" not null,
    primary key (sync_point_id, book_id),
    foreign key (sync_point_id) references sync_point (id)
);

create table sync_point_book
(
    sync_point_id                         varchar collate "C" not null,
    book_id                               varchar collate "C" not null,
    book_created_date                     timestamp not null,
    book_last_modified_date               timestamp not null,
    book_file_last_modified               timestamp not null,
    book_file_size                        bigint not null,
    book_file_hash                        varchar collate "C" not null,
    book_metadata_last_modified_date      timestamp not null,
    book_read_progress_last_modified_date timestamp,
    synced                                boolean not null default false,
    book_thumbnail_id                     varchar collate "C",
    primary key (sync_point_id, book_id),
    foreign key (sync_point_id) references sync_point (id)
);

create table sync_point_readlist
(
    sync_point_id               varchar collate "C" not null,
    readlist_id                 varchar collate "C" not null,
    readlist_name               varchar collate "C" not null,
    readlist_created_date       timestamp not null,
    readlist_last_modified_date timestamp not null,
    synced                      boolean not null default false,
    primary key (sync_point_id, readlist_id),
    foreign key (sync_point_id) references sync_point (id)
);

create table sync_point_readlist_book
(
    sync_point_id varchar collate "C" not null,
    readlist_id   varchar collate "C" not null,
    book_id       varchar collate "C" not null,
    primary key (sync_point_id, readlist_id, book_id),
    foreign key (sync_point_id) references sync_point (id)
);

create table sync_point_readlist_removed_synced
(
    sync_point_id varchar collate "C" not null,
    readlist_id   varchar collate "C" not null,
    primary key (sync_point_id, readlist_id),
    foreign key (sync_point_id) references sync_point (id)
);

create table user_role
(
    user_id varchar collate "C" not null,
    role    varchar collate "C" not null,
    primary key (user_id, role),
    foreign key (user_id) references "user" (id)
);

create table client_settings_global
(
    key                varchar collate "C" not null,
    value              varchar collate "C" not null,
    allow_unauthorized boolean not null default false,
    primary key (key)
);

create table client_settings_user
(
    user_id varchar collate "C" not null,
    key     varchar collate "C" not null,
    value   varchar collate "C" not null,
    primary key (key, user_id),
    foreign key (user_id) references "user" (id)
);

create table book_projection
(
    book_id            varchar collate "C" not null,
    profile            varchar collate "C" not null,
    file_size          bigint not null,
    created_date       timestamp not null default (now() at time zone 'utc'),
    last_modified_date timestamp not null default (now() at time zone 'utc'),
    primary key (book_id, profile),
    foreign key (book_id) references book (id)
);

create table book_metadata_notable_entities
(
    kind    varchar collate "C" not null,
    name    varchar collate collation_unicode_3 not null,
    book_id varchar collate "C" not null,
    foreign key (book_id) references book (id)
);

create table book_metadata_aggregation_notable_entities
(
    kind      varchar collate "C" not null,
    name      varchar collate collation_unicode_3 not null,
    series_id varchar collate "C" not null,
    foreign key (series_id) references series (id)
);

create index idx__thumbnail_book__book_id on thumbnail_book (book_id);
create index idx__book__series_id on book (series_id);
create index idx__book__library_id on book (library_id);
create index idx__book_metadata_author__book_id on book_metadata_author (book_id);
create index idx__book_metadata_tag__book_id on book_metadata_tag (book_id);
create index idx__media_file__book_id on media_file (book_id);
create index idx__series__library_id on series (library_id);
create index idx__series_metadata_genre__series_id on series_metadata_genre (series_id);
create index idx__series_metadata_tag__series_id on series_metadata_tag (series_id);
create index idx__book_metadata_aggregation_author__series_id on book_metadata_aggregation_author (series_id);
create index idx__book__created_date on book (created_date);
create index idx__book_metadata_link__book_id on book_metadata_link (book_id);
create index idx__series_metadata_sharing__series_id on series_metadata_sharing (series_id);
create index idx__book_metadata_aggregation_tag__series_id on book_metadata_aggregation_tag (series_id);
create index idx__thumbnail_collection__collection_id on thumbnail_collection (collection_id);
create index idx__thumbnail_readlist__readlist_id on thumbnail_readlist (readlist_id);
create index idx__thumbnail_series__series_id on thumbnail_series (series_id);
create index idx__authentication_activity__user_id on authentication_activity (user_id);
create index idx__book_metadata__number_sort on book_metadata (number_sort);
create index idx__series__last_modified_date on series (last_modified_date);
create index idx__series__created_date on series (created_date);
create index idx__book_metadata__release_date on book_metadata (release_date);
create index idx__read_progress__last_modified_date on read_progress (last_modified_date);
create index idx__media__status on media (status);
create index idx__series_metadata_link__series_id on series_metadata_link (series_id);
create index idx__series_metadata_alternate_title__series_id on series_metadata_alternate_title (series_id);
create index idx__series_metadata__title on series_metadata (title);
create index idx__thumbnail_book__width on thumbnail_book (width);
create index idx__thumbnail_book__height on thumbnail_book (height);
create index idx__thumbnail_book__file_size on thumbnail_book (file_size);
create index idx__user_api_key__user_id on user_api_key (user_id);
create index idx__sync_point__user_id on sync_point (user_id);
create index idx__book_metadata_notable_entities__book_id on book_metadata_notable_entities (book_id);
create index idx__book_metadata_aggregation_notable_entities__series_id on book_metadata_aggregation_notable_entities (series_id);
create index idx__collection_series__series_id on collection_series (series_id);
create index idx__readlist_book__book_id on readlist_book (book_id);
create index idx__read_progress__user_id on read_progress (user_id);
create index idx__read_progress_series__user_id on read_progress_series (user_id);
create index idx__client_settings_user__user_id on client_settings_user (user_id);
create index idx__user_library_sharing__library_id on user_library_sharing (library_id);
create index idx__user_sharing__user_id on user_sharing (user_id);

create view series_and_book_tag as
select bmat.tag, bmat.series_id
from book_metadata_aggregation_tag bmat
union all
select smt.tag, smt.series_id
from series_metadata_tag smt;

insert into server_settings (key, value)
values ('DELETE_EMPTY_COLLECTIONS', case when ${delete-empty-collections} then '1' else '0' end),
       ('DELETE_EMPTY_READLISTS', case when ${delete-empty-read-lists} then '1' else '0' end),
       ('REMEMBER_ME_KEY', upper(replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''))),
       ('REMEMBER_ME_DURATION', '365');
