package com.azusachino.hako.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import coil3.ColorImage
import coil3.Image
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.azusachino.hako.HakoApplication
import com.azusachino.hako.collection.CollectionUi
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.item.WorkScreen
import com.azusachino.hako.item.WorkUi
import com.azusachino.hako.settings.CollectionTab
import com.azusachino.hako.settings.CollectionViewMode
import com.azusachino.hako.settings.GridSize
import com.azusachino.hako.settings.SortOrder
import com.azusachino.hako.shell.CollectionScreen
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AC-97: cards ask Bangumi for the card-sized address with a memory key that follows that address,
 * the details page keeps the full one and reads whichever card image is in memory as its
 * placeholder, and the app's one image loader keeps a 500 MB disk cache at Coil's default
 * directory. Source: <https://coil-kt.github.io/coil/composetest/#composition> for the fake loader.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-560dpi")
@OptIn(DelicateCoilApi::class)
class CoverLoadingTest {
  @get:Rule val compose = createComposeRule()

  private val bangumi = "https://lain.bgm.tv/pic/cover/l/aa/bb/1001.jpg"
  private val common = "https://lain.bgm.tv/r/400/pic/cover/l/aa/bb/1001.jpg"
  private val medium = "https://lain.bgm.tv/r/800/pic/cover/l/aa/bb/1001.jpg"

  private val requests = Collections.synchronizedList(mutableListOf<ImageRequest>())
  private lateinit var memoryCache: MemoryCache

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    memoryCache = MemoryCache.Builder().maxSizeBytes(16L * 1024 * 1024).build()
    val loader =
      ImageLoader.Builder(context)
        .memoryCache(memoryCache)
        .components {
          add(
            Interceptor { chain ->
              requests += chain.request
              ErrorResult(ColorImage(), chain.request, IOException("test image request"))
            },
          )
        }
        .build()
    SingletonImageLoader.setUnsafe(loader)
  }

  @After
  fun tearDown() {
    SingletonImageLoader.reset()
  }

  private fun awaitRequests(predicate: (ImageRequest) -> Boolean) {
    compose.waitUntil(TIMEOUT) { requests.any(predicate) }
  }

  private fun putUnsampledCardImage(url: String, widthPx: Int, image: Image) {
    memoryCache.set(
      MemoryCache.Key("card:" + cardCoverUrl(url, widthPx)),
      MemoryCache.Value(image, mapOf("coil#is_sampled" to false)),
    )
  }

  @Test
  fun aCardAsksForTheCommonAddressAndTheCardMemoryKey() {
    compose.setContent {
      CoverImage(url = bangumi, contentDescription = "Cover", modifier = Modifier.width(56.dp))
    }
    awaitRequests { it.data == common }

    val request = requests.first { it.data == common }
    assertEquals(common, (request.data as String))
    assertEquals("card:$common", request.memoryCacheKey)
  }

  @Test
  fun aCardWiderThan400AsksForTheMediumAddress() {
    compose.setContent {
      CoverImage(url = bangumi, contentDescription = "Cover", modifier = Modifier.width(150.dp))
    }
    awaitRequests { it.data == medium }

    val request = requests.first { it.data == medium }
    assertEquals(medium, (request.data as String))
    assertEquals("card:$medium", request.memoryCacheKey)
  }

  @Test
  fun collectionLargeGridAsksForTheMediumAddress() {
    val state =
      CollectionScreen.State(
        tab = CollectionTab.ALL,
        kind = null,
        query = "",
        sort = SortOrder.LAST_UPDATED,
        viewMode = CollectionViewMode.GRID,
        gridSize = GridSize.LARGE,
        counts =
          mapOf(
            CollectionTab.ALL to 1,
            CollectionTab.CURRENT to 1,
            CollectionTab.PLANNING to 0,
            CollectionTab.COMPLETED to 0,
            CollectionTab.PAUSED to 0,
            CollectionTab.DROPPED to 0,
          ),
        entries =
          listOf(
            CollectionScreen.Entry(
              id = "a1",
              title = "Cosmos",
              coverUrl = bangumi,
              kind = Kind.ANIME,
              status = Status.CURRENT,
              progress = 4,
              progressLabel = "4 / 12",
            ),
          ),
        refreshing = false,
        eventSink = {},
      )
    compose.setContent { CollectionUi().Content(state, Modifier) }

    awaitRequests { it.data == medium }
    assertTrue(
      requests.any { it.data == medium && it.memoryCacheKey == "card:$medium" },
    )
  }

  @Test
  fun aLargeCardDoesNotTakeAnUnsampledSmallCardBitmapFromMemory() {
    val small = ColorImage(color = 0xFF336699.toInt(), width = 400, height = 600)
    val fresh = ColorImage(color = 0xFF996633.toInt(), width = 800, height = 1200)
    // A 400px card image can live under the current address key or the older shared key.
    listOf("card:$bangumi", "card:$common").forEach { key ->
      memoryCache.set(
        MemoryCache.Key(key),
        MemoryCache.Value(small, mapOf("coil#is_sampled" to false)),
      )
    }
    val app = RuntimeEnvironment.getApplication()
    val loader =
      ImageLoader.Builder(app)
        .memoryCache(memoryCache)
        .components {
          add(
            Fetcher.Factory<Uri> { _, _, _ ->
              object : Fetcher {
                override suspend fun fetch(): FetchResult =
                  ImageFetchResult(fresh, isSampled = true, dataSource = DataSource.NETWORK)
              }
            },
            Uri::class,
          )
        }
        .build()
    SingletonImageLoader.setUnsafe(loader)
    val request = cardCoverRequest(app, bangumi, 650)

    assertEquals(medium, request.data)
    assertEquals("card:$medium", request.memoryCacheKey)
    assertEquals("card:$common", request.placeholderMemoryCacheKey?.key)
    val result = runBlocking { loader.execute(request) }
    assertTrue("result was $result", result is SuccessResult)
    val image = result.image!!
    assertNotEquals(small, image)
    assertEquals(800, image.width)
  }

  @Test
  fun theDetailsPageCoverAndBackdropRequestTheFullAddress() {
    compose.setContent { WorkUi().Content(workState(), Modifier) }

    awaitRequests { it.data == bangumi && it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val backdrop = requests.first { it !== poster && it.data == bangumi }

    assertEquals(bangumi, poster.data)
    assertEquals(bangumi, backdrop.data)
    assertEquals("full:$bangumi", poster.memoryCacheKey)
    assertNotEquals("card:$common", poster.memoryCacheKey)
    assertNotEquals("card:$medium", poster.memoryCacheKey)
    assertTrue(requests.none { it.data == common || it.data == medium })
  }

  @Test
  fun theDetailPosterPlaceholderPrefersTheWideCardImageInMemory() {
    val small = ColorImage(color = 0xFF336699.toInt(), width = 400, height = 600)
    val large = ColorImage(color = 0xFF996633.toInt(), width = 800, height = 1200)
    putUnsampledCardImage(bangumi, 400, small)
    putUnsampledCardImage(bangumi, 800, large)
    compose.setContent { WorkUi().Content(workState(), Modifier) }

    awaitRequests { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }

    assertEquals("card:$medium", poster.placeholderMemoryCacheKey?.key)
    assertNotEquals(fullCoverMemoryKey(bangumi), poster.placeholderMemoryCacheKey?.key)
  }

  @Test
  fun theDetailPosterPlaceholderUsesTheNarrowCardImageWhenOnlyThatIsInMemory() {
    val small = ColorImage(color = 0xFF336699.toInt(), width = 400, height = 600)
    putUnsampledCardImage(bangumi, 400, small)
    compose.setContent { WorkUi().Content(workState(), Modifier) }

    awaitRequests { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }

    assertEquals("card:$common", poster.placeholderMemoryCacheKey?.key)
    assertNotEquals(fullCoverMemoryKey(bangumi), poster.placeholderMemoryCacheKey?.key)
  }

  @Test
  fun theDetailPosterPlaceholderIsAbsentWhenMemoryHoldsNoCardImage() {
    val anilist = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx1001.jpg"
    compose.setContent { WorkUi().Content(workState(coverUrl = anilist), Modifier) }

    awaitRequests { it.memoryCacheKey == fullCoverMemoryKey(anilist) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(anilist) }
    assertNull(poster.placeholderMemoryCacheKey?.key)
  }

  @Test
  fun theDetailPosterPlaceholderUsesAnAniListsOneCardImage() {
    val anilist = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx1001.jpg"
    val small = ColorImage(color = 0xFF336699.toInt(), width = 400, height = 600)
    putUnsampledCardImage(anilist, 400, small)
    compose.setContent { WorkUi().Content(workState(coverUrl = anilist), Modifier) }

    awaitRequests { it.memoryCacheKey == fullCoverMemoryKey(anilist) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(anilist) }
    assertEquals("card:$anilist", poster.placeholderMemoryCacheKey?.key)
  }

  @Test
  fun theAppImageLoaderHasA500MbDiskCacheAtCoilsDefaultDirectory() {
    val app = RuntimeEnvironment.getApplication() as HakoApplication
    val loader = app.newImageLoader(app)
    val disk = loader.diskCache!!

    assertEquals(500L * 1024 * 1024, disk.maxSize)
    assertEquals(
      app.cacheDir.resolve(HakoApplication.COVER_DISK_CACHE_DIR).absolutePath,
      disk.directory.toString(),
    )
  }

  @Test
  fun aTestsOwnSingletonLoaderStillWinsOverTheApplicationFactory() {
    val app = RuntimeEnvironment.getApplication() as HakoApplication
    SingletonImageLoader.reset()
    try {
      val appLoader = SingletonImageLoader.get(app)
      assertEquals(500L * 1024 * 1024, appLoader.diskCache!!.maxSize)

      val own = ImageLoader.Builder(app).build()
      SingletonImageLoader.setUnsafe(own)
      assertEquals(own, SingletonImageLoader.get(app))
    } finally {
      SingletonImageLoader.reset()
    }
  }

  private fun workState(coverUrl: String = bangumi) =
    WorkScreen.State(
      title = "Cosmos",
      coverUrl = coverUrl,
      otherNames = emptyList(),
      kind = Kind.ANIME,
      total = null,
      subject = null,
      bangumiId = null,
      eventSink = {},
    )

  private companion object {
    const val TIMEOUT = 5_000L
  }
}
