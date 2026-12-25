package org.gotson.komga.infrastructure.datasource

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.api.configuration.FluentConfiguration
import org.gotson.komga.infrastructure.configuration.KomgaProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.session.jdbc.config.annotation.SpringSessionDataSource
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteDataSource
import javax.sql.DataSource

@Configuration
class DataSourcesConfiguration(
  private val komgaProperties: KomgaProperties,
) {
  private val postgresql = komgaProperties.postgresql

  // bean names are kept when using PostgreSQL, to limit the differences with upstream
  @Bean("sqliteDataSourceRW")
  @Primary
  fun sqliteDataSourceRW(): DataSource =
    if (postgresql.enabled)
      buildPostgresqlDataSource("PostgresqlMainPoolRW", postgresql.schema, postgresql.writePoolSize)
    else
      buildDataSource("SqliteMainPoolRW", SqliteUdfDataSource::class.java, komgaProperties.database)
        .apply {
          // force pool size to 1 if the pool is only used for writes
          if (komgaProperties.database.shouldSeparateReadFromWrites()) this.maximumPoolSize = 1
        }

  @Bean("sqliteDataSourceRO")
  fun sqliteDataSourceRO(): DataSource =
    if (postgresql.enabled)
      buildPostgresqlDataSource("PostgresqlMainPoolRO", postgresql.schema, postgresql.poolSize)
    else if (komgaProperties.database.shouldSeparateReadFromWrites())
      buildDataSource("SqliteMainPoolRO", SqliteUdfDataSource::class.java, komgaProperties.database)
    else
      sqliteDataSourceRW()

  @Bean("tasksDataSourceRW")
  fun tasksDataSourceRW(): DataSource =
    if (postgresql.enabled)
      buildPostgresqlDataSource("PostgresqlTasksPoolRW", postgresql.tasksSchema, 1)
    else
      buildDataSource("SqliteTasksPoolRW", SQLiteDataSource::class.java, komgaProperties.tasksDb)
        .apply {
          // pool size is always 1:
          // - if there's only 1 pool for read and writes, size should be 1
          // - if there's a separate read pool, the write pool size should be 1
          this.maximumPoolSize = 1
        }

  @Bean("tasksDataSourceRO")
  fun tasksDataSourceRO(): DataSource =
    if (postgresql.enabled)
      buildPostgresqlDataSource("PostgresqlTasksPoolRO", postgresql.tasksSchema, 2)
    else if (komgaProperties.tasksDb.shouldSeparateReadFromWrites())
      buildDataSource("SqliteTasksPoolRO", SQLiteDataSource::class.java, komgaProperties.tasksDb)
    else
      tasksDataSourceRW()

  @ConditionalOnProperty(
    value = ["komga.jdbc-session-enabled"],
    havingValue = "true",
    matchIfMissing = false,
  )
  @Bean("sessionsDataSource")
  @SpringSessionDataSource
  fun sessionsDataSource(): DataSource =
    if (postgresql.enabled)
      buildPostgresqlDataSource("PostgresqlSessionsPool", postgresql.sessionsSchema, 2)
    else
      buildDataSource("SqliteSessionsPool", SQLiteDataSource::class.java, komgaProperties.sessionsDb)

  // Spring Boot only migrates the @Primary datasource
  @Bean
  fun postgresqlSchemaCustomizer() =
    FlywayConfigurationCustomizer { configuration ->
      if (postgresql.enabled) configuration.postgresql(postgresql, postgresql.schema)
    }

  private fun buildPostgresqlDataSource(
    poolName: String,
    schema: String,
    poolSize: Int,
  ) = HikariDataSource(
    HikariConfig().apply {
      this.jdbcUrl = postgresql.url
      this.username = postgresql.username
      this.password = postgresql.password
      this.schema = schema
      this.poolName = poolName
      this.maximumPoolSize = poolSize
      // dates are stored as UTC in columns without timezone
      this.connectionInitSql = "SET TIME ZONE 'UTC'"
    },
  )

  private fun buildDataSource(
    poolName: String,
    dataSourceClass: Class<out SQLiteDataSource>,
    databaseProps: KomgaProperties.Database,
  ): HikariDataSource {
    val extraPragmas =
      databaseProps.pragmas.let {
        if (it.isEmpty()) {
          ""
        } else {
          (if (databaseProps.file.contains("?")) "&" else "?") + it.map { (key, value) -> "$key=$value" }.joinToString(separator = "&")
        }
      }

    val dataSource =
      DataSourceBuilder
        .create()
        .driverClassName("org.sqlite.JDBC")
        .url("jdbc:sqlite:${databaseProps.file}$extraPragmas")
        .type(dataSourceClass)
        .build()

    with(dataSource) {
      setEnforceForeignKeys(true)
      setGetGeneratedKeys(false)
    }
    with(databaseProps) {
      journalMode?.let { dataSource.setJournalMode(it.name) }
      busyTimeout?.let { dataSource.config.busyTimeout = it.toMillis().toInt() }
    }

    val poolSize =
      if (databaseProps.isMemory())
        1
      else if (databaseProps.poolSize != null)
        databaseProps.poolSize!!
      else
        Runtime.getRuntime().availableProcessors().coerceAtMost(databaseProps.maxPoolSize)

    return HikariDataSource(
      HikariConfig().apply {
        this.dataSource = dataSource
        this.poolName = poolName
        this.maximumPoolSize = poolSize
      },
    )
  }

  fun KomgaProperties.Database.isMemory() = file.contains(":memory:") || file.contains("mode=memory")

  fun KomgaProperties.Database.shouldSeparateReadFromWrites(): Boolean = !isMemory() && journalMode == SQLiteConfig.JournalMode.WAL
}

/**
 * Flyway needs multiple connections for PostgreSQL, so it can't use a pool limited to a single connection.
 */
internal fun FluentConfiguration.postgresql(
  postgresql: KomgaProperties.Postgresql,
  schema: String,
): FluentConfiguration =
  dataSource(postgresql.url, postgresql.username, postgresql.password)
    .defaultSchema(schema)
