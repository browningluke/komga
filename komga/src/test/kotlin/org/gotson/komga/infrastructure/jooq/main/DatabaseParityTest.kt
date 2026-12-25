package org.gotson.komga.infrastructure.jooq.main

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.gotson.komga.domain.model.Author
import org.gotson.komga.domain.model.BookPage
import org.gotson.komga.domain.model.KomgaUser
import org.gotson.komga.domain.model.Media
import org.gotson.komga.domain.model.ReadList
import org.gotson.komga.domain.model.ReadProgress
import org.gotson.komga.domain.model.SearchContext
import org.gotson.komga.domain.model.SearchField
import org.gotson.komga.domain.model.SeriesCollection
import org.gotson.komga.domain.model.SeriesSearch
import org.gotson.komga.domain.model.makeBook
import org.gotson.komga.domain.model.makeLibrary
import org.gotson.komga.domain.model.makeSeries
import org.gotson.komga.domain.persistence.BookMetadataRepository
import org.gotson.komga.domain.persistence.BookRepository
import org.gotson.komga.domain.persistence.KomgaUserRepository
import org.gotson.komga.domain.persistence.LibraryRepository
import org.gotson.komga.domain.persistence.ReadProgressRepository
import org.gotson.komga.domain.persistence.SeriesMetadataRepository
import org.gotson.komga.domain.persistence.SeriesRepository
import org.gotson.komga.domain.service.KomgaUserLifecycle
import org.gotson.komga.domain.service.LibraryLifecycle
import org.gotson.komga.domain.service.SeriesLifecycle
import org.gotson.komga.infrastructure.search.LuceneEntity
import org.gotson.komga.infrastructure.search.LuceneHelper
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Covers behaviour that differs between SQLite and PostgreSQL if not handled explicitly.
 */
@SpringBootTest
class DatabaseParityTest(
  @Autowired private val referentialDao: ReferentialDao,
  @Autowired private val seriesDtoDao: SeriesDtoDao,
  @Autowired private val bookDtoDao: BookDtoDao,
  @Autowired private val collectionDao: SeriesCollectionDao,
  @Autowired private val readListDao: ReadListDao,
  @Autowired private val pageHashDao: PageHashDao,
  @Autowired private val mediaDao: MediaDao,
  @Autowired private val bookRepository: BookRepository,
  @Autowired private val bookMetadataRepository: BookMetadataRepository,
  @Autowired private val seriesRepository: SeriesRepository,
  @Autowired private val seriesMetadataRepository: SeriesMetadataRepository,
  @Autowired private val readProgressRepository: ReadProgressRepository,
  @Autowired private val userRepository: KomgaUserRepository,
  @Autowired private val userLifecycle: KomgaUserLifecycle,
  @Autowired private val libraryRepository: LibraryRepository,
  @Autowired private val libraryLifecycle: LibraryLifecycle,
  @Autowired private val seriesLifecycle: SeriesLifecycle,
) {
  private val library = makeLibrary()
  private val user = KomgaUser("parity@example.org", "")
  private val context = SearchContext(user)
  private val seriesNames = listOf("éclair", "Zorro", "Eclipse", "abc", "_1")

  @MockkBean(relaxed = true)
  private lateinit var luceneHelper: LuceneHelper

  @BeforeAll
  fun setup() {
    libraryRepository.insert(library)
    userRepository.insert(user)

    seriesNames.forEach { name ->
      val series = seriesLifecycle.createSeries(makeSeries(name, library.id))
      seriesLifecycle.addBooks(series, listOf(makeBook("book $name", libraryId = library.id, seriesId = series.id)))
      seriesMetadataRepository.findById(series.id).let { seriesMetadataRepository.update(it.copy(ageRating = if (name == "abc") null else 10)) }
    }

    val books = bookRepository.findAll().sortedBy { it.name }
    books.forEachIndexed { index, book ->
      bookMetadataRepository.update(
        bookMetadataRepository.findById(book.id).copy(
          releaseDate = if (index < 2) null else LocalDate.of(2000 + index, 1, 1),
          authors = listOf(Author("Émile Zola", "writer"), Author("bob $index", "writer")),
        ),
      )
      mediaDao.update(
        mediaDao.findById(book.id).copy(
          status = Media.Status.READY,
          pages = listOf(BookPage("1.jpg", "image/jpeg", fileHash = "hashA", fileSize = 10), BookPage("2.jpg", "image/jpeg", fileHash = "hashB", fileSize = 20L + index)),
        ),
      )
    }
  }

  @BeforeEach
  fun resetMocks() {
    every { luceneHelper.searchEntitiesIds(null, any()) } returns null
  }

  @AfterAll
  fun tearDown() {
    collectionDao.deleteAll()
    readListDao.deleteAll()
    userLifecycle.deleteUser(user)
    libraryLifecycle.deleteLibrary(library)
  }

  @Test
  fun `when searching authors then search is case and accent insensitive`() {
    listOf("emile", "ÉMILE", "émile z", "ZOLA").forEach {
      assertThat(referentialDao.findAuthorsNames(context, it, null, null, Pageable.unpaged()).content)
        .describedAs(it)
        .containsExactly("Émile Zola")
    }
    assertThat(referentialDao.findAuthorsNames(context, null, null, null, Pageable.unpaged()).content)
      .containsExactly("bob 0", "bob 1", "bob 2", "bob 3", "bob 4", "Émile Zola")
  }

  @Test
  fun `when searching with regex then search is case insensitive`() {
    @Suppress("DEPRECATION")
    val found = seriesDtoDao.findAll(SeriesSearch(regexSearch = "^E" to SearchField.TITLE), context, Pageable.unpaged())

    assertThat(found.content.map { it.name }).containsExactly("Eclipse")

    @Suppress("DEPRECATION")
    val lower = seriesDtoDao.findAll(SeriesSearch(regexSearch = "^z" to SearchField.TITLE), context, Pageable.unpaged())

    assertThat(lower.content.map { it.name }).containsExactly("Zorro")
  }

  @Test
  fun `when counting by first character then groups are returned`() {
    val found = seriesDtoDao.countByFirstCharacter(SeriesSearch(), context)

    assertThat(found.first().group).isEqualTo("_")
    assertThat(found.associate { it.group.lowercase() to it.count }).isEqualTo(mapOf("_" to 1, "a" to 1, "e" to 1, "é" to 1, "z" to 1))
  }

  @Test
  fun `given updated users and libraries when finding all then order is stable`() {
    val libraries = libraryRepository.findAll().map { it.id }
    val otherUser = KomgaUser("parity2@example.org", "")
    val otherLibrary = makeLibrary("other")
    userRepository.insert(otherUser)
    libraryRepository.insert(otherLibrary)

    userRepository.update(userRepository.findByIdOrNull(user.id)!!)
    libraryRepository.update(libraryRepository.findById(library.id))

    assertThat(userRepository.findAll().map { it.id }).containsSubsequence(user.id, otherUser.id)
    assertThat(libraryRepository.findAll().map { it.id }).isEqualTo(libraries + otherLibrary.id)

    userLifecycle.deleteUser(otherUser)
    libraryLifecycle.deleteLibrary(otherLibrary)
  }

  @Test
  fun `when sorting by name then unicode collation is used`() {
    val found = seriesDtoDao.findAll(context, PageRequest.of(0, 20, Sort.by("name")))

    assertThat(found.content.map { it.name }).containsExactly("_1", "abc", "éclair", "Eclipse", "Zorro")
  }

  @Test
  fun `when sorting by a nullable field then nulls are the smallest`() {
    val asc = bookDtoDao.findAll(context, PageRequest.of(0, 20, Sort.by("metadata.releaseDate"))).content.map { it.metadata.releaseDate?.year }
    val desc = bookDtoDao.findAll(context, PageRequest.of(0, 20, Sort.by("metadata.releaseDate").descending())).content.map { it.metadata.releaseDate?.year }

    assertThat(asc).containsExactly(null, null, 2002, 2003, 2004)
    assertThat(desc).containsExactly(2004, 2003, 2002, null, null)
    assertThat(referentialDao.findAgeRatings(context, null, Pageable.unpaged()).content).containsExactly(10)
  }

  @Test
  fun `when sorting by relevance then search order is used`() {
    val series = seriesRepository.findAll().map { it.id }
    val collections = listOf("a", "b", "c").map { SeriesCollection(name = it, seriesIds = series) }
    collections.forEach { collectionDao.insert(it) }
    val readLists = listOf("a", "b", "c").map { ReadList(name = it) }
    readLists.forEach { readListDao.insert(it) }
    every { luceneHelper.searchEntitiesIds("term", LuceneEntity.Collection) } returns listOf(collections[1].id, collections[2].id, collections[0].id)
    every { luceneHelper.searchEntitiesIds("term", LuceneEntity.ReadList) } returns listOf(readLists[1].id, readLists[2].id, readLists[0].id)
    val page = PageRequest.of(0, 20, Sort.by("relevance"))

    assertThat(collectionDao.findAll(context, page, null, "term").content.map { it.name }).containsExactly("b", "c", "a")
    assertThat(readListDao.findAll(context, page, null, "term").content.map { it.name }).containsExactly("b", "c", "a")
  }

  @Test
  fun `given ties when browsing pages then elements are sorted by id`() {
    val series = seriesRepository.findAll().map { it.id }.sorted()
    val books = bookRepository.findAll().map { it.id }.sorted()
    val collections = (1..30).map { SeriesCollection(name = "tie $it", seriesIds = series) }.onEach { collectionDao.insert(it) }
    val readLists = (1..30).map { ReadList(name = "tie $it") }.onEach { readListDao.insert(it) }

    // PostgreSQL moves updated rows, and would return them in a different order
    series.reversed().forEach { seriesRepository.update(seriesRepository.findByIdOrNull(it)!!) }
    books.reversed().forEach { bookRepository.update(bookRepository.findByIdOrNull(it)!!) }
    collections.reversed().forEach { collectionDao.update(it) }
    readLists.reversed().forEach { readListDao.update(it) }

    fun <T> browse(
      sort: Sort,
      find: (Pageable) -> Page<T>,
    ): List<T> = generateSequence(find(PageRequest.of(0, 2, sort))) { if (it.hasNext()) find(PageRequest.of(it.number + 1, 2, sort)) else null }.flatMap { it.content }.toList()

    assertThat(browse(Sort.by("media.status")) { bookDtoDao.findAll(context, it) }.map { it.id }).isEqualTo(books)
    assertThat(browse(Sort.by("booksCount")) { seriesDtoDao.findAll(context, it) }.map { it.id }).isEqualTo(series)
    assertThat(browse(Sort.unsorted()) { collectionDao.findAll(context, it) }.map { it.id }).containsSubsequence(collections.map { it.id })
    assertThat(browse(Sort.unsorted()) { readListDao.findAll(context, it) }.map { it.id }).containsSubsequence(readLists.map { it.id })

    collections.forEach { collectionDao.delete(it.id) }
    readLists.forEach { readListDao.delete(it.id) }
  }

  @Test
  fun `when finding unknown page hashes then they can be sorted by all fields`() {
    listOf("hash", "fileSize", "matchCount", "totalSize").forEach { sort ->
      val found = pageHashDao.findAllUnknown(PageRequest.of(0, 20, Sort.by(sort))).content

      assertThat(found.map { it.hash }).describedAs(sort).containsExactlyInAnyOrder("hashA", "hashB")
      assertThat(found.map { it.matchCount }).describedAs(sort).containsExactly(5, 5)
      if (sort != "matchCount") assertThat(found.first().hash).describedAs(sort).isEqualTo("hashA")
    }
  }

  @Test
  fun `when books are read then series are sorted by read date with unread last`() {
    val book = bookRepository.findAll().first { it.name == "book abc" }
    readProgressRepository.save(ReadProgress(book.id, user.id, 1, true))

    val found = seriesDtoDao.findAll(context, PageRequest.of(0, 20, Sort.by("readDate").descending()))

    assertThat(found.content.first().name).isEqualTo("abc")
    assertThat(found.content.first().booksReadCount).isEqualTo(1)
  }

  @Test
  fun `when storing dates then sub-second precision is kept`() {
    val series = seriesRepository.findAll().first()
    val date = LocalDateTime.of(2020, 1, 1, 12, 30, 15, 789_000_000)
    seriesRepository.update(series.copy(fileLastModified = date))

    assertThat(seriesRepository.findByIdOrNull(series.id)!!.fileLastModified).isEqualTo(date)
  }

  @Test
  fun `given more values than bind parameters when deleting then no error is thrown`() {
    readProgressRepository.deleteByBookIds((1..70_000).map { "unknown$it" })
  }
}
