package org.gotson.komga.infrastructure.datasource

import org.assertj.core.api.Assertions.assertThat
import org.gotson.komga.jooq.main.DefaultSchema
import org.jooq.Schema
import org.jooq.Table
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.time.LocalDateTime
import javax.sql.DataSource
import org.gotson.komga.jooq.tasks.DefaultSchema as TasksDefaultSchema

/**
 * Ensures the PostgreSQL migrations are kept up to date with the SQLite migrations.
 */
class SchemaParityTest {
  /**
   * The first PostgreSQL migration covers all the previous SQLite migrations.
   * Afterwards every SQLite migration must have a PostgreSQL migration with the same version, even if there is nothing to do.
   */
  @ParameterizedTest
  @ValueSource(strings = ["db", "tasks", "sessions"])
  fun `given SQLite migrations then PostgreSQL migrations exist for the same versions`(database: String) {
    val postgresql = getVersions(database, "postgresql")
    val sqlite = getVersions(database, "sqlite")

    assertThat(postgresql).isNotEmpty
    assertThat(sqlite).contains(postgresql.first())
    assertThat(postgresql).isEqualTo(sqlite.filter { it >= postgresql.first() })
  }

  private fun getVersions(
    database: String,
    vendor: String,
  ): List<String> =
    PathMatchingResourcePatternResolver()
      .getResources("classpath*:$database/migration/$vendor/V*__*")
      .mapNotNull { it.filename }
      // ignore classes generated for lambdas
      .filterNot { it.contains('$') || it.contains("Kt.class") }
      .map { it.substringBefore("__") }
      .distinct()
      .sorted()

  @SpringBootTest
  @EnabledIfSystemProperty(named = "komga.postgresql.url", matches = ".+")
  @Nested
  inner class Tables(
    @Autowired private val dataSource: DataSource,
    @Autowired @Qualifier("tasksDataSourceRW") private val tasksDataSource: DataSource,
  ) {
    @Test
    fun `given main database then PostgreSQL tables are the same as SQLite`() {
      assertSameTables(DefaultSchema.DEFAULT_SCHEMA, dataSource)
    }

    @Test
    fun `given tasks database then PostgreSQL tables are the same as SQLite`() {
      assertSameTables(TasksDefaultSchema.DEFAULT_SCHEMA, tasksDataSource)
    }

    private fun assertSameTables(
      schema: Schema,
      dataSource: DataSource,
    ) {
      val jdbcTemplate = JdbcTemplate(dataSource)
      // nullability is not available for views
      val views = jdbcTemplate.queryForList("select table_name from information_schema.views where table_schema = current_schema()", String::class.java)

      val expected = schema.tables.filterNot { it.name.startsWith("flyway") }.associate { it.name.lowercase() to it.describe(it.name.lowercase() in views) }

      val actual =
        jdbcTemplate
          .queryForList("select * from information_schema.columns where table_schema = current_schema() and table_name not like 'flyway%' order by table_name, ordinal_position")
          .groupBy({ it["table_name"] as String }) {
            val nullable = it["table_name"] !in views && it["is_nullable"] == "YES"
            "${it["column_name"]} ${it["data_type"]}${if (nullable) " null" else ""}"
          }

      assertThat(actual.keys).containsExactlyInAnyOrderElementsOf(expected.keys)
      expected.forEach { (table, columns) -> assertThat(actual[table]).describedAs(table).isEqualTo(columns) }

      val primaryKeys =
        jdbcTemplate
          .queryForList(
            """
            select c.table_name, k.column_name
            from information_schema.table_constraints c
            join information_schema.key_column_usage k using (constraint_schema, constraint_name, table_name)
            where c.constraint_type = 'PRIMARY KEY' and c.constraint_schema = current_schema() and c.table_name not like 'flyway%'
            order by k.ordinal_position
            """.trimIndent(),
          ).groupBy({ it["table_name"] }, { it["column_name"] })
      val expectedPrimaryKeys =
        schema.tables
          .filterNot { it.name.startsWith("flyway") }
          .mapNotNull { table -> table.primaryKey?.let { key -> table.name.lowercase() to key.fields.map { it.name.lowercase() } } }
          .toMap()
      assertThat(primaryKeys).isEqualTo(expectedPrimaryKeys)
    }

    // SQLite allows nullable primary keys
    private fun Table<*>.describe(isView: Boolean) =
      fields().map {
        val type =
          when (it.type) {
            String::class.java -> "character varying"
            Boolean::class.javaObjectType -> "boolean"
            Int::class.javaObjectType -> "integer"
            Long::class.javaObjectType -> "bigint"
            Float::class.javaObjectType -> "real"
            LocalDate::class.java -> "date"
            LocalDateTime::class.java -> "timestamp without time zone"
            ByteArray::class.java -> "bytea"
            else -> it.type.name
          }
        "${it.name.lowercase()} $type${if (!isView && it.dataType.nullable() && it !in primaryKey?.fields.orEmpty()) " null" else ""}"
      }
  }
}
