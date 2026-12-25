package org.gotson.komga.infrastructure.configuration

import jakarta.annotation.PostConstruct
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.convert.DurationUnit
import org.springframework.stereotype.Component
import org.springframework.validation.annotation.Validated
import org.sqlite.SQLiteConfig.JournalMode
import java.time.Duration
import java.time.temporal.ChronoUnit
import kotlin.io.path.Path
import kotlin.io.path.createDirectories

@Component
@ConfigurationProperties(prefix = "komga")
@Validated
class KomgaProperties {
  @PostConstruct
  private fun makeDirs() {
    try {
      Path(database.file).parent.createDirectories()
      Path(tasksDb.file).parent.createDirectories()
    } catch (_: Exception) {
    }
  }

  @Positive
  var pageHashing: Int = 3

  @Positive
  var epubDivinaLetterCountThreshold: Int = 15

  var oauth2AccountCreation: Boolean = false

  var oidcEmailVerification: Boolean = true

  var jdbcSessionEnabled: Boolean = true

  var database = Database()

  var tasksDb = Database()

  var sessionsDb = Database()

  /**
   * When [Postgresql.url] is set, PostgreSQL is used instead of SQLite for all databases.
   */
  @Valid
  var postgresql = Postgresql()

  var cors = Cors()

  var lucene = Lucene()

  var configDir: String? = null

  var kobo = Kobo()

  val fonts = Fonts()

  class Cors {
    var allowedOrigins: List<String> = emptyList()
  }

  class Database {
    @get:NotBlank
    var file: String = ""

    @get:Positive
    var batchChunkSize: Int = 1000

    @get:Positive
    var poolSize: Int? = null

    @get:Positive
    var maxPoolSize: Int = 1

    var journalMode: JournalMode? = JournalMode.WAL

    @DurationUnit(ChronoUnit.SECONDS)
    var busyTimeout: Duration? = null

    var pragmas: Map<String, String> = emptyMap()

    var checkLocalFilesystem: Boolean = true
  }

  class Postgresql {
    var url: String? = null

    var username: String? = null

    var password: String? = null

    /**
     * Schema for the main database. Tasks and sessions use the same name suffixed with _tasks and _sessions.
     */
    @get:Pattern(regexp = "[a-z_][a-z0-9_]{0,50}")
    var schema: String = "komga"

    @get:Positive
    var poolSize: Int = 10

    /**
     * Writes are serialized by default, like for SQLite.
     */
    @get:Positive
    var writePoolSize: Int = 1

    val enabled: Boolean
      get() = !url.isNullOrBlank()

    val tasksSchema: String
      get() = "${schema}_tasks"

    val sessionsSchema: String
      get() = "${schema}_sessions"
  }

  class Fonts {
    @get:NotBlank
    var dataDirectory: String = ""
  }

  class Lucene {
    @get:NotBlank
    var dataDirectory: String = ""

    var indexAnalyzer = IndexAnalyzer()

    @DurationUnit(ChronoUnit.SECONDS)
    var commitDelay: Duration = Duration.ofSeconds(2)

    class IndexAnalyzer {
      @get:Positive
      var minGram: Int = 3

      @get:Positive
      var maxGram: Int = 10

      var preserveOriginal: Boolean = true
    }
  }

  class Kobo {
    @get:Positive
    var syncItemLimit: Int = 100

    var kepubifyPath: String? = null
  }
}
