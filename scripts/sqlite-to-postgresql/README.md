# SQLite to PostgreSQL

Copies everything from the SQLite databases of Komga into PostgreSQL: libraries, users, read progress, collections, read lists, metadata, posters, settings, API keys, sessions, and pending tasks.

The SQLite files are never modified. PostgreSQL is changed in a single transaction, after checking that every value was copied: if anything fails, nothing is changed.

Requires [uv](https://docs.astral.sh/uv/), which downloads the dependencies when running the script.

## Usage

1. Both sides must use the same version of the database. Komga 1.30.1 to 1.30.3 match the first version with PostgreSQL support. The script stops if the versions are different.
2. Start Komga with an empty PostgreSQL database, so it creates the tables. Don't create a user. Then **stop it**.
3. **Stop the Komga instance that uses SQLite**, and copy all the `*.sqlite*` files from its configuration directory. If there are `-wal` files, they contain the latest changes, and must be copied too.
4. Try it. This does everything, then undoes it:

   ```
   export PGPASSWORD=...
   uv run migrate.py --sqlite-dir path/to/files --postgres-url postgresql://komga@localhost:5432/komga --dry-run
   ```

5. Run the same command without `--dry-run`.
6. Delete the `lucene` directory of the new instance if it's kept between restarts, then start Komga. The search index is rebuilt on startup.

Libraries must be available at the same path as before. `application.yml` and custom fonts are not in the database, and must be copied separately.

Use `--schema` if `komga.postgresql.schema` was changed.

## Problems

- **Rows that refer to something that doesn't exist anymore**: PostgreSQL doesn't accept them, unlike some older versions of Komga. They are listed by table. `--skip-orphans` leaves them out, along with everything that depends on them.
- **Not empty**: only a database that was never used can be the target. To start again, stop Komga, **delete everything it stored in PostgreSQL**, then go back to step 2:

  ```sql
  drop schema komga, komga_tasks, komga_sessions cascade;
  ```

## Tests

`uv run test_migrate.py`
