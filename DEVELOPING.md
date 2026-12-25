# Development guidelines

Thanks a lot for contributing to Komga!

## Commit messages

Komga's commit messages follow the [Conventional Commits](https://www.conventionalcommits.org/) standard. This enables automatic versioning, releases, and release notes generation.

## Project organization

Komga is composed of 4 projects:
- `komga`: a Spring Boot backend server that hosts the APIs, but also serves the static assets of the frontend.
- `komga-webui`: the legacy VueJS frontend, built at compile time and served by the backend at runtime.
- `next-ui`: the new VueJS frontend, built at compile time and served by the backend at runtime.
- `komga-tray`: a thin desktop wrapper that displays a tray-icon

Check the `README.md` files in each project for more details.

## PostgreSQL

SQLite is the default database. PostgreSQL 15 or later is used instead for the main, tasks, and sessions databases when `komga.postgresql.url` is set:

| Property                            | Environment variable               | Default |
|-------------------------------------|------------------------------------|---------|
| `komga.postgresql.url`              | `KOMGA_POSTGRESQL_URL`             |         |
| `komga.postgresql.username`         | `KOMGA_POSTGRESQL_USERNAME`        |         |
| `komga.postgresql.password`         | `KOMGA_POSTGRESQL_PASSWORD`        |         |
| `komga.postgresql.schema`           | `KOMGA_POSTGRESQL_SCHEMA`          | `komga` |
| `komga.postgresql.pool-size`        | `KOMGA_POSTGRESQL_POOLSIZE`        | `10`    |
| `komga.postgresql.write-pool-size`  | `KOMGA_POSTGRESQL_WRITEPOOLSIZE`   | `1`     |

The schemas `komga`, `komga_tasks`, and `komga_sessions` are created on startup, so the user needs the `CREATE` privilege on the database. The database must use the `UTF8` encoding. See `komga/docker/docker-compose.postgresql.yml` for an example.

Limitations:
- Existing SQLite databases are not imported automatically. Use `scripts/sqlite-to-postgresql` to copy them.
- Only a single instance of Komga can use a given schema.
- Connection poolers in transaction mode, like PgBouncer, are not supported.
- `write-pool-size` should stay at `1`: concurrent writes have not been tested.
- The deprecated `search_regex` parameter uses the PostgreSQL syntax for regular expressions.

### Migrations

Every SQLite migration in `komga/src/flyway` needs a PostgreSQL migration with the same version, in the sibling `postgresql` directory, even if there is nothing to do. Columns must be in the same order, and columns sorted with `unicode3()` must use `collate collation_unicode_3`. `SchemaParityTest` checks the versions, and that the resulting tables are the same.

### Tests

`./gradlew :komga:testPostgresql` runs the test suite against PostgreSQL. Use a disposable database, as schemas are not removed:

```
docker run -d -p 5432:5432 -e POSTGRES_USER=komga -e POSTGRES_PASSWORD=komga -e POSTGRES_DB=komga postgres:18 -c max_connections=500 -c max_locks_per_transaction=256
```

Set `KOMGA_TEST_POSTGRESQL_URL`, `KOMGA_TEST_POSTGRESQL_USERNAME`, and `KOMGA_TEST_POSTGRESQL_PASSWORD` to use another database.
