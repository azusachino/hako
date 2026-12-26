package com.azusachino.hako.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AC-97: cards ask Bangumi for the card-sized address and the details page keeps the full one, with
 * the card's bitmap as its placeholder key; and the app's one image loader keeps a 500 MB disk
 * cache at Coil's default directory. Source:
 * <https://coil-kt.github.io/coil/composetest/#composition> for the fake loader.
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

  @Before
  fun setUp() {
    val context = RuntimeEnvironment.getApplication()
    val loader =
      ImageLoader.Builder(context)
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

  @Test
  fun aCardAsksForTheCommonAddressAndTheCardMemoryKey() {
    compose.setContent {
      CoverImage(url = bangumi, contentDescription = "Cover", modifier = Modifier.width(56.dp))
    }
    awaitRequests { it.data == common }

    val request = requests.first { it.data == common }
    assertEquals(common, (request.data as String))
    assertEquals(cardCoverMemoryKey(bangumi), request.memoryCacheKey)
  }

  @Test
  fun aCardWiderThan400AsksForTheMediumAddress() {
    compose.setContent {
      CoverImage(url = bangumi, contentDescription = "Cover", modifier = Modifier.width(150.dp))
    }
    awaitRequests { it.data == medium }

    assertEquals(medium, (requests.first { it.data == medium }.data as String))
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
      requests.any { it.data == medium && it.memoryCacheKey == cardCoverMemoryKey(bangumi) },
    )
  }

  @Test
  fun theDetailsPageCoverAndBackdropRequestTheFullAddress() {
    compose.setContent { WorkUi().Content(workState(), Modifier) }

    awaitRequests { it.data == bangumi && it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val backdrop = requests.first { it !== poster && it.data == bangumi }

    assertEquals(bangumi, poster.data)
    assertEquals(bangumi, backdrop.data)
    assertNotEquals(cardCoverMemoryKey(bangumi), poster.memoryCacheKey)
    assertTrue(requests.none { it.data == common || it.data == medium })
  }

  @Test
  fun theDetailPostersPlaceholderKeyIsTheCardsKey() {
    val state = workState()
    compose.setContent {
      Box {
        CoverImage(url = bangumi, contentDescription = "Cover", modifier = Modifier.width(56.dp))
        WorkUi().Content(state, Modifier)
      }
    }
    awaitRequests { it.data == common }
    awaitRequests { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }
    val cardKey = requests.first { it.data == common }.memoryCacheKey
    assertEquals(cardCoverMemoryKey(bangumi), cardKey)
    val poster = requests.first { it.memoryCacheKey == fullCoverMemoryKey(bangumi) }

    assertEquals(cardKey, poster.placeholderMemoryCacheKey?.key)
    assertNotEquals(fullCoverMemoryKey(bangumi), poster.placeholderMemoryCacheKey?.key)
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
    val own = ImageLoader.Builder(app).build()
    SingletonImageLoader.reset()
    SingletonImageLoader.setSafe { own }

    assertEquals(own, SingletonImageLoader.get(app))
  }

  private fun workState() =
    WorkScreen.State(
      title = "Cosmos",
      coverUrl = bangumi,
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
