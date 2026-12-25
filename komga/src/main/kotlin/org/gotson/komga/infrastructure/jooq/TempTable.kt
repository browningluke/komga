package org.gotson.komga.infrastructure.jooq

import com.github.f4b6a3.tsid.TsidCreator
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import java.io.Closeable

/**
 * Temporary table with a single STRING column.
 * This is made to store collection of values that are too long to be specified in a query condition,
 * by using a sub-select instead.
 *
 * The table name is automatically generated, and the table is dropped when the object is closed.
 *
 * On PostgreSQL no table is created, the values are bound as an array instead.
 */
class TempTable private constructor(
  private val dslContext: DSLContext,
  val name: String,
) : Closeable {
  constructor(dslContext: DSLContext) : this(dslContext, generateName())

  private var created = false

  // PostgreSQL can bind an array, which avoids the cost of creating tables
  private val useArray = dslContext.family() == SQLDialect.POSTGRES
  private var values: Collection<String> = emptyList()

  fun create() {
    dslContext.execute("CREATE TEMPORARY TABLE $name (STRING varchar NOT NULL PRIMARY KEY );")
    created = true
  }

  fun insertTempStrings(
    batchSize: Int,
    collection: Collection<String>,
  ) {
    if (useArray) {
      values = values + collection
      return
    }
    if (!created) create()
    if (collection.isNotEmpty()) {
      collection.chunked(batchSize).forEach { chunk ->
        dslContext
          .batch(
            dslContext
              .insertInto(DSL.table(DSL.name(name)), DSL.field(DSL.name("STRING"), String::class.java))
              .values(null as String?)
              .onConflictDoNothing(),
          ).also { step ->
            chunk.forEach {
              step.bind(it)
            }
          }.execute()
      }
    }
  }

  fun selectTempStrings() =
    dslContext
      .select(DSL.field(DSL.name("STRING"), String::class.java))
      .from(if (useArray) DSL.unnest(values.toTypedArray()).`as`(name, "STRING") else DSL.table(DSL.name(name)))

  override fun close() {
    if (created) dslContext.dropTableIfExists(name).execute()
  }

  companion object {
    private fun generateName() = "temp_${TsidCreator.getTsid256()}"

    /**
     * Executes the given [block] using a [TempTable] and then closes it properly.
     * If the provided [collection] is null, the [TempTable] is not created.
     *
     * A [DSLContext] with a pinned connection is passed to the [block].
     */
    fun <R> DSLContext.useTempTable(
      batchSize: Int,
      collection: Collection<String>?,
      block: (DSLContext, TempTable) -> R,
    ): R =
      this.connectionResult { connection ->
        val pinnedDsl = DSL.using(connection, dialect(), settings())

        TempTable(pinnedDsl).use { tempTable ->
          if (collection !== null) tempTable.insertTempStrings(batchSize, collection)
          block(pinnedDsl, tempTable)
        }
      }
  }
}
