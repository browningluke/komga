# /// script
# requires-python = ">=3.11"
# dependencies = ["psycopg[binary]==3.3.11"]
# ///
"""Copies the SQLite databases of Komga into PostgreSQL. See README.md."""

import argparse
import hashlib
import re
import shutil
import sqlite3
import struct
import sys
import tempfile
import time
from collections import Counter
from graphlib import TopologicalSorter
from pathlib import Path

import psycopg
from psycopg import sql

# file, suffix of the PostgreSQL schema
DATABASES = [("database.sqlite", ""), ("tasks.sqlite", "_tasks"), ("sessions.sqlite", "_sessions")]
# if any of those contain data, the target is in use
IN_USE_TABLES = ["library", "user", "collection", "readlist"]
HISTORY = "flyway_schema_history"
BATCH = 1000

DATE = re.compile(r"([+-]?\d{4,})-(\d\d)-(\d\d)")
DATETIME = re.compile(r"([^ T]+)[ T](\d\d):(\d\d)(?::(\d\d)(?:\.(\d+))?)?Z?")


class MigrationError(Exception):
    pass


def convert_date(value):
    match = DATE.fullmatch(value)
    if not match:
        raise ValueError("not a date")
    # Java has a year 0, PostgreSQL uses 1 BC
    year = int(match[1])
    era = "" if year > 0 else " BC"
    return f"{year if year > 0 else 1 - year:04}-{match[2]}-{match[3]}{era}"


def convert_timestamp(value):
    match = DATETIME.fullmatch(value)
    if not match:
        raise ValueError("not a timestamp")
    date, bc, _ = convert_date(match[1]).partition(" BC")
    # PostgreSQL rounds to microseconds, which could move the date to the next millisecond, and Komga would see the file as modified
    fraction = (match[5] or "")[:6].rstrip("0")
    return f"{date} {match[2]}:{match[3]}:{match[4] or '00'}{'.' if fraction else ''}{fraction}{bc}"


def convert(value, data_type):
    """Converts a SQLite value to what PostgreSQL returns for that value, so both can be compared."""
    if value is None:
        return None
    match data_type:
        case "character varying":
            if isinstance(value, bytes):
                raise ValueError("binary data in a text column")
            # PostgreSQL can't store NUL characters
            return str(value).replace("\0", "")
        case "integer" | "bigint":
            number = int(value)
            if number != float(value) and str(number) != str(value):
                raise ValueError("not an integer")
            return number
        case "boolean":
            if value not in (0, 1):
                raise ValueError("not a boolean")
            return bool(value)
        case "real":
            return struct.unpack("f", struct.pack("f", float(value)))[0]
        case "timestamp without time zone":
            return convert_timestamp(value)
        case "date":
            return convert_date(value)
        case "bytea":
            if not isinstance(value, bytes):
                raise ValueError("not binary data")
            return value
    raise ValueError(f"unsupported type {data_type}")


class Checksum:
    """Count and checksum of rows, regardless of their order."""

    def __init__(self):
        self.count = 0
        self.total = 0

    def add(self, row):
        # digest binary data first, as its repr is slow
        values = repr([hashlib.md5(v).digest() if isinstance(v, bytes) else v for v in row])
        self.count += 1
        self.total += int.from_bytes(hashlib.md5(values.encode()).digest())

    def __eq__(self, other):
        return (self.count, self.total) == (other.count, other.total)


def quote(name):
    return '"' + name.replace('"', '""') + '"'


class Migration:
    """Copies a single SQLite file to a single PostgreSQL schema."""

    def __init__(self, path, schema, pg):
        self.path = path
        self.schema = schema
        self.pg = pg
        self.lite = self.open_sqlite(path)
        # a single transaction, to read a consistent state
        self.lite.execute("begin")
        self.skipped = {}

    def open_sqlite(self, path):
        """Opens the database without ever modifying the original files."""
        sidecars = [f for f in (path.with_name(path.name + suffix) for suffix in ("-wal", "-journal")) if f.is_file() and f.stat().st_size]
        if not sidecars:
            return sqlite3.connect(f"{path.resolve().as_uri()}?immutable=1", uri=True, isolation_level=None)
        # Komga was not stopped cleanly: SQLite needs to write to recover the latest changes, so use a copy
        self.temp = tempfile.TemporaryDirectory(prefix="komga-migrate-")
        for file in [path, *sidecars]:
            shutil.copy(file, self.temp.name)
        return sqlite3.connect(Path(self.temp.name) / path.name, isolation_level=None)

    def table(self, name):
        return sql.Identifier(self.schema, name)

    def check(self):
        result = self.lite.execute("pragma quick_check(1)").fetchone()[0]
        if result != "ok":
            raise MigrationError(f"{self.path} is corrupted: {result}")
        self.load_columns()
        self.check_version()
        self.check_tables()
        self.load_foreign_keys()

    def load_columns(self):
        rows = self.pg.execute(
            """
            select table_name, column_name, data_type
            from information_schema.columns join information_schema.tables using (table_schema, table_name)
            where table_schema = %s and table_type = 'BASE TABLE' order by table_name, ordinal_position
            """,
            [self.schema],
        ).fetchall()
        self.columns = {}
        for table, column, data_type in rows:
            self.columns.setdefault(table, {})[column] = data_type

    def check_version(self):
        if HISTORY not in self.columns:
            raise MigrationError(f"The schema {self.schema} has no Komga tables. Start Komga once with PostgreSQL to create them, then stop it.")
        if not self.lite.execute("select 1 from sqlite_master where name = ?", [HISTORY]).fetchone():
            raise MigrationError(f"{self.path} is not a Komga database")
        source = max(int(v) for (v,) in self.lite.execute(f"select version from {HISTORY} where success and version is not null"))
        query = sql.SQL("select version from {} where success and version is not null").format(self.table(HISTORY))
        target = max(int(v) for (v,) in self.pg.execute(query))
        if source != target:
            older = "SQLite" if source < target else "PostgreSQL"
            raise MigrationError(
                f"{self.path.name} has version {source}, but the schema {self.schema} has version {target}. "
                f"Both must be the same: upgrade the Komga instance that uses {older}, and start it once."
            )
        del self.columns[HISTORY]

    def check_tables(self):
        source = {}
        for (table,) in self.lite.execute("select name from sqlite_master where type = 'table' and name not like 'sqlite\\_%' escape '\\'").fetchall():
            source[table.lower()] = {row[1].lower() for row in self.lite.execute(f"pragma table_info({quote(table)})")}
        source.pop(HISTORY, None)
        target = {table: set(columns) for table, columns in self.columns.items()}
        if source != target:
            names = sorted(t for t in source.keys() | target.keys() if source.get(t) != target.get(t))
            raise MigrationError(f"{self.path.name} and the schema {self.schema} have different tables or columns: {', '.join(names)}")

    def load_foreign_keys(self):
        # (table, column) -> (parent table, parent column)
        self.foreign_keys = {}
        rows = self.pg.execute(
            """
            select c.relname, a.attname, p.relname, pa.attname, cardinality(k.conkey)
            from pg_constraint k
            join pg_class c on c.oid = k.conrelid
            join pg_class p on p.oid = k.confrelid
            join pg_attribute a on a.attrelid = c.oid and a.attnum = k.conkey[1]
            join pg_attribute pa on pa.attrelid = p.oid and pa.attnum = k.confkey[1]
            where k.contype = 'f' and k.connamespace = %s::regnamespace
            """,
            [quote(self.schema)],
        )
        for table, column, parent, parent_column, size in rows:
            if size != 1:
                raise MigrationError(f"Foreign keys with multiple columns are not supported: {table}")
            self.foreign_keys[table, column] = (parent, parent_column)
        # parents must be copied before their children
        graph = {table: {parent for (child, _), (parent, _) in self.foreign_keys.items() if child == table} for table in self.columns}
        self.tables = list(TopologicalSorter(graph).static_order())

    def find_orphans(self):
        """Finds rows whose parent doesn't exist, or whose parent is itself an orphan."""
        for table in self.tables:
            rowids = set()
            for (child, column), (parent, parent_column) in self.foreign_keys.items():
                if child != table:
                    continue
                rowids.update(
                    r
                    for (r,) in self.lite.execute(
                        f"select c.rowid from {quote(table)} c where c.{quote(column)} is not null "
                        f"and not exists (select 1 from {quote(parent)} p where p.{quote(parent_column)} = c.{quote(column)})"
                    )
                )
                for rowid in self.skipped.get(parent, ()):
                    rowids.update(
                        r
                        for (r,) in self.lite.execute(
                            f"select rowid from {quote(table)} where {quote(column)} = (select {quote(parent_column)} from {quote(parent)} where rowid = ?)", [rowid]
                        )
                    )
            if rowids:
                self.skipped[table] = rowids

    def empty(self):
        self.pg.execute(sql.SQL("truncate {}").format(sql.SQL(", ").join(map(self.table, self.tables))))

    def copy(self):
        for table in self.tables:
            start = time.monotonic()
            columns = self.columns[table]
            expected, removed = self.copy_table(table, columns)
            if self.read_table(table, columns) != expected:
                raise MigrationError(f"{self.schema}.{table} is different after the copy")
            skipped = len(self.skipped.get(table, ()))
            print(f"  {table:<45}{expected.count:>12,} rows{time.monotonic() - start:>8.1f}s{f'  ({skipped} orphans skipped)' if skipped else ''}")
            for column, count in removed.items():
                print(f"    warning: removed NUL characters from {count} values of {table}.{column}")
        for table in self.tables:
            self.pg.execute(sql.SQL("analyze {}").format(self.table(table)))

    def copy_table(self, table, columns):
        checksum = Checksum()
        removed = Counter()
        skipped = self.skipped.get(table, ())
        source = self.lite.execute(f"select rowid, {', '.join(map(quote, columns))} from {quote(table)}")
        statement = sql.SQL("copy {} ({}) from stdin").format(self.table(table), sql.SQL(", ").join(map(sql.Identifier, columns)))
        with self.pg.cursor() as cursor, cursor.copy(statement) as copy:
            while rows := source.fetchmany(BATCH):
                for rowid, *row in rows:
                    if rowid in skipped:
                        continue
                    for i, (column, data_type) in enumerate(columns.items()):
                        if isinstance(row[i], str) and "\0" in row[i]:
                            removed[column] += 1
                        try:
                            row[i] = convert(row[i], data_type)
                        except (ValueError, TypeError, OverflowError) as e:
                            raise MigrationError(f"{self.path.name}, table {table}, column {column}, rowid {rowid}: can't convert {str(row[i])[:100]!r} to {data_type}: {e}") from None
                    checksum.add(row)
                    copy.write_row(row)
        return checksum, removed

    def read_table(self, table, columns):
        checksum = Checksum()
        fields = [
            sql.SQL("{}::text" if data_type in ("timestamp without time zone", "date") else "{}").format(sql.Identifier(column)) for column, data_type in columns.items()
        ]
        # a named cursor doesn't load the whole table in memory
        with self.pg.cursor("verify", binary=True) as cursor:
            cursor.itersize = BATCH
            cursor.execute(sql.SQL("select {} from {}").format(sql.SQL(", ").join(fields), self.table(table)))
            for row in cursor:
                checksum.add(row)
        return checksum


def check_target(pg, schema):
    if pg.execute("select 1 from pg_stat_activity where datname = current_database() and pid <> pg_backend_pid() and application_name = 'PostgreSQL JDBC Driver'").fetchone():
        raise MigrationError("Komga seems to be connected to the PostgreSQL database. Stop it first.")
    for table in IN_USE_TABLES:
        if pg.execute(sql.SQL("select 1 from {} limit 1").format(sql.Identifier(schema, table))).fetchone():
            raise MigrationError(f"{schema}.{table} is not empty. Only a database that was never used by Komga can be the target.")


def migrate(sqlite_dir, postgres_url, schema="komga", dry_run=False, skip_orphans=False):
    if not (sqlite_dir / DATABASES[0][0]).is_file():
        raise MigrationError(f"{DATABASES[0][0]} not found in {sqlite_dir}")

    # everything is a single transaction: nothing is changed unless everything succeeds
    with psycopg.connect(postgres_url) as pg:
        pg.execute("set datestyle = 'ISO, YMD'")
        pg.execute("set lock_timeout = '10s'")
        migrations = []
        for file, suffix in DATABASES:
            if (sqlite_dir / file).is_file():
                migrations.append(Migration(sqlite_dir / file, schema + suffix, pg))
            else:
                print(f"{file} not found, skipping it")

        print("Checking the databases")
        for migration in migrations:
            migration.check()
        check_target(pg, schema)
        for migration in migrations:
            migration.find_orphans()
        orphans = [f"  {m.schema}.{table}: {len(rowids)}" for m in migrations for table, rowids in m.skipped.items()]
        if orphans:
            print("Rows that refer to something that doesn't exist anymore:", *orphans, sep="\n")
            if not skip_orphans:
                raise MigrationError("PostgreSQL doesn't accept those rows. Use --skip-orphans to leave them out.")

        for migration in migrations:
            print(f"Copying {migration.path.name} to {migration.schema}")
            migration.empty()
            migration.copy()

        if dry_run:
            pg.rollback()
    print("Dry run successful, nothing was changed" if dry_run else "Migration successful")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sqlite-dir", type=Path, required=True, help="directory with database.sqlite, tasks.sqlite, and sessions.sqlite")
    parser.add_argument("--postgres-url", required=True, help="for example postgresql://komga@localhost:5432/komga, the password can be set with PGPASSWORD")
    parser.add_argument("--schema", default="komga", help="same as komga.postgresql.schema (default: %(default)s)")
    parser.add_argument("--dry-run", action="store_true", help="copy and verify everything, then undo it")
    parser.add_argument("--skip-orphans", action="store_true", help="leave out rows that refer to something that doesn't exist anymore")
    args = parser.parse_args()
    try:
        migrate(args.sqlite_dir, args.postgres_url, args.schema, args.dry_run, args.skip_orphans)
    except (MigrationError, psycopg.Error, sqlite3.Error) as e:
        # PostgreSQL shows the whole row, which can be large
        sys.exit(f"Error: {str(e)[:500]}\nNothing was changed.")


if __name__ == "__main__":
    main()
