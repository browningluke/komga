# /// script
# requires-python = ">=3.11"
# dependencies = ["psycopg[binary]==3.3.11"]
# ///
"""Run with: uv run test_migrate.py"""

import unittest

from migrate import Checksum, convert

TIMESTAMP = "timestamp without time zone"


class ConvertTest(unittest.TestCase):
    def test_valid(self):
        for value, data_type, expected in [
            (None, "boolean", None),
            ("2024-01-02 03:04:05", TIMESTAMP, "2024-01-02 03:04:05"),
            ("2024-01-02T03:04", TIMESTAMP, "2024-01-02 03:04:00"),
            ("2024-01-02 03:04:05.0", TIMESTAMP, "2024-01-02 03:04:05"),
            ("2024-01-02 03:04:05.120", TIMESTAMP, "2024-01-02 03:04:05.12"),
            ("2024-01-02 03:04:05.123999999", TIMESTAMP, "2024-01-02 03:04:05.123999"),
            ("2024-12-31 23:59:59.999999999", TIMESTAMP, "2024-12-31 23:59:59.999999"),
            ("2024-01-02", "date", "2024-01-02"),
            ("0000-01-01", "date", "0001-01-01 BC"),
            ("+20201-01-01", "date", "20201-01-01"),
            (0, "boolean", False),
            (1, "boolean", True),
            (5, "integer", 5),
            ("5", "integer", 5),
            (5.0, "bigint", 5),
            (2**62 + 1, "bigint", 2**62 + 1),
            (1.5, "real", 1.5),
            (1, "real", 1.0),
            (5, "character varying", "5"),
            ("a\0b", "character varying", "ab"),
            (b"\0\1", "bytea", b"\0\1"),
        ]:
            with self.subTest(value=value, data_type=data_type):
                self.assertEqual(convert(value, data_type), expected)

    def test_invalid(self):
        for value, data_type in [
            (2, "boolean"),
            ("true", "boolean"),
            (1.5, "integer"),
            ("abc", "integer"),
            ("yesterday", TIMESTAMP),
            (1704164645000, TIMESTAMP),
            ("2024", "date"),
            ("text", "bytea"),
            (b"binary", "character varying"),
            (1, "unknown"),
        ]:
            with self.subTest(value=value, data_type=data_type), self.assertRaises((ValueError, TypeError)):
                convert(value, data_type)

    def test_checksum(self):
        def checksum(*rows):
            result = Checksum()
            for row in rows:
                result.add(row)
            return result

        self.assertEqual(checksum([1, "a"], [2, b"b"]), checksum((2, b"b"), (1, "a")))
        self.assertNotEqual(checksum([1, "a"]), checksum([1, "b"]))
        self.assertNotEqual(checksum([None]), checksum([""]))
        self.assertNotEqual(checksum([1], [1]), checksum([1]))


if __name__ == "__main__":
    unittest.main()
