package com.azusachino.hako.di

import android.app.Application
import android.app.UiModeManager
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.work.WorkManager
import com.azusachino.hako.BuildConfig
import com.azusachino.hako.accounts.AccountSignIn
import com.azusachino.hako.accounts.BangumiSession
import com.azusachino.hako.accounts.HardcoverSession
import com.azusachino.hako.accounts.RefreshingTracker
import com.azusachino.hako.add.ItemSetup
import com.azusachino.hako.core.model.Tracker
import com.azusachino.hako.core.model.TrackerId
import com.azusachino.hako.core.model.TrackerResult
import com.azusachino.hako.core.sync.SyncDriver
import com.azusachino.hako.data.BackupLibrary
import com.azusachino.hako.data.HakoDatabase
import com.azusachino.hako.data.HakoMigrations
import com.azusachino.hako.data.HakoRepository
import com.azusachino.hako.data.TokenStore
import com.azusachino.hako.explore.TrendingSource
import com.azusachino.hako.importer.ImportJob
import com.azusachino.hako.importer.ImportSource
import com.azusachino.hako.item.SubjectSource
import com.azusachino.hako.item.TrackerSubjectSource
import com.azusachino.hako.plugin.TrackerPluginRegistry
import com.azusachino.hako.settings.PreferencesSettingsStore
import com.azusachino.hako.settings.SettingsStore
import com.azusachino.hako.settings.backup.auto.AutoBackupFolders
import com.azusachino.hako.settings.backup.auto.AutoBackupResultStore
import com.azusachino.hako.settings.settingsDataStore
import com.azusachino.hako.sync.HakoWorkerFactory
import com.azusachino.hako.sync.SyncScheduler
import com.azusachino.hako.sync.WorkManagerSyncScheduler
import com.azusachino.hako.trackers.AniListTracker
import com.azusachino.hako.trackers.BangumiAuth
import com.azusachino.hako.trackers.BangumiTracker
import com.azusachino.hako.trackers.Collected
import com.azusachino.hako.trackers.HardcoverAuth
import com.azusachino.hako.trackers.HardcoverTracker
import com.azusachino.hako.ui.theme.AppNightMode
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.time.Clock

/**
 * Everything the app's data and sync layers need, in one container so the workers, the screens and
 * the graph all reach the same instances.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DataProviders {
  private const val DATABASE_NAME = "hako.db"

  /**
   * Room 3 needs a driver; the framework driver is the documented Android one. Source:
   * <https://developer.android.com/training/data-storage/room#usage> and
   * <https://developer.android.com/jetpack/androidx/releases/room3>
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideDatabase(application: Application): HakoDatabase =
    Room.databaseBuilder<HakoDatabase>(application, DATABASE_NAME)
      .setDriver(AndroidSQLiteDriver())
      .addMigrations(*HakoMigrations.ALL.toTypedArray())
      .build()

  /** AC-4: a token lives in app-private storage the backup rules exclude (see [TokenStore]). */
  @SingleIn(AppScope::class)
  @Provides
  fun provideTokenStore(application: Application): TokenStore =
    TokenStore(File(application.filesDir, TokenStore.DIR_NAME))

  /**
   * AC-44 to AC-48: the app's one settings file, read as a `Flow` by every section and by the
   * Library. Preferences DataStore refuses a second instance for one file in a process, so the
   * graph hands out this one. Source:
   * <https://developer.android.com/topic/libraries/architecture/datastore>.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideSettingsStore(application: Application): SettingsStore =
    PreferencesSettingsStore(application.settingsDataStore)

  /**
   * AC-72: the registry over `:trackers`' descriptors and the Enable/Pin keys, which Global Search,
   * the TrackingSheet and Settings -> Trackers all read instead of branching on a [TrackerId].
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideTrackerPluginRegistry(settings: SettingsStore): TrackerPluginRegistry =
    TrackerPluginRegistry(settings)

  @SingleIn(AppScope::class) @Provides fun provideEngine(): HttpClientEngine = OkHttp.create()

  @SingleIn(AppScope::class)
  @Provides
  fun provideBangumi(engine: HttpClientEngine): BangumiTracker = BangumiTracker(engine)

  /**
   * design.md §5.1, §5.2, §5.3, §14 slices 1–4: the Explore tab's reads are trackers-only
   * operations (they are not on `:core`'s [Tracker] interface), so they reach the screen through
   * this one adapter — the same door [provideImportSource] opens for Bangumi's collection read —
   * and the journey's debug graph prunes this binding to answer from the fake network (AC-24).
   */
  @Provides
  fun provideTrendingSource(
    bangumi: BangumiTracker,
    aniList: AniListTracker,
  ): TrendingSource =
    object : TrendingSource {
      override suspend fun trending(limit: Int, offset: Int) = bangumi.trending(limit, offset)

      override suspend fun trendingAniList(
        page: Int,
        perPage: Int,
        season: String?,
        seasonYear: Int?,
      ) = aniList.trending(page = page, perPage = perPage, season = season, seasonYear = seasonYear)

      override suspend fun tagged(
        tag: String?,
        limit: Int,
        offset: Int,
        airDateFrom: String?,
        airDateTo: String?,
      ) = bangumi.tagged(tag, limit, offset, airDateFrom, airDateTo)

      override suspend fun calendar() = bangumi.calendar()
    }

  /**
   * docs/spec.md's subject display data: the Detail page's read-only subject reads are
   * trackers-only operations reached through one adapter, the way [provideTrendingSource] carries
   * Explore's reads; the journey's debug graph prunes this binding to answer from memory (AC-24).
   */
  @Provides
  fun provideSubjectSource(
    bangumi: BangumiTracker,
    hardcover: HardcoverTracker,
    hardcoverSession: HardcoverSession,
    tokenStore: TokenStore,
  ): SubjectSource = TrackerSubjectSource(bangumi, hardcover, hardcoverSession, tokenStore)

  /**
   * design.md §5.2: the clock the calendar's *today* reads, in the device's own zone. One
   * injectable instance so a test fixes it to a known weekday.
   */
  @SingleIn(AppScope::class) @Provides fun provideClock(): Clock = Clock.systemDefaultZone()

  @SingleIn(AppScope::class)
  @Provides
  fun provideAniList(engine: HttpClientEngine): AniListTracker = AniListTracker(engine)

  @SingleIn(AppScope::class)
  @Provides
  fun provideHardcover(engine: HttpClientEngine): HardcoverTracker = HardcoverTracker(engine)

  /**
   * AC-39: Bangumi's OAuth client and the renewal of its tokens, on the engine every client here
   * shares. The id and secret are gitignored `local.properties`'s `hako.bangumi.clientId` and
   * `hako.bangumi.clientSecret`, which reach here through `BuildConfig`; absent, the browser button
   * is disabled and a pasted token still works.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideBangumiSession(engine: HttpClientEngine, tokenStore: TokenStore): BangumiSession =
    BangumiSession(
      auth = BangumiAuth(engine),
      store = tokenStore,
      clientId = BuildConfig.BANGUMI_CLIENT_ID,
      clientSecret = BuildConfig.BANGUMI_CLIENT_SECRET,
    )

  /**
   * AC-83: Hardcover's OAuth 2.1 public client and serialized rotating refresh, on the shared HTTP
   * engine. The client id is gitignored `local.properties`'s `hako.hardcover.clientId` (no secret);
   * absent, the browser button is disabled and pasting a token still works as a secondary action.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideHardcoverSession(engine: HttpClientEngine, tokenStore: TokenStore): HardcoverSession =
    HardcoverSession(
      auth = HardcoverAuth(engine),
      store = tokenStore,
      clientId = BuildConfig.HARDCOVER_CLIENT_ID,
    )

  /**
   * AC-39 and AC-83: Bangumi and Hardcover are wrapped by [RefreshingTracker] so every call — pull,
   * drain, search, facts — renews its token at one serialized seam without callers knowing tokens
   * expire.
   */
  @Provides
  fun provideTrackers(
    bangumi: BangumiTracker,
    aniList: AniListTracker,
    hardcover: HardcoverTracker,
    bangumiSession: BangumiSession,
    hardcoverSession: HardcoverSession,
  ): Map<TrackerId, Tracker> =
    mapOf(
      TrackerId.BANGUMI to RefreshingTracker(bangumi, bangumiSession),
      TrackerId.ANILIST to aniList,
      TrackerId.HARDCOVER to RefreshingTracker(hardcover, hardcoverSession),
    )

  @Provides fun provideDriver(trackers: Map<TrackerId, Tracker>): SyncDriver = SyncDriver(trackers)

  @Provides
  fun provideWorkManager(application: Application): WorkManager =
    WorkManager.getInstance(application)

  @Provides
  fun provideSyncScheduler(workManager: Lazy<WorkManager>): SyncScheduler =
    WorkManagerSyncScheduler(workManager)

  @SingleIn(AppScope::class)
  @Provides
  fun provideRepository(
    database: HakoDatabase,
    driver: SyncDriver,
    tokenStore: TokenStore,
    scheduler: SyncScheduler,
    trackers: Map<TrackerId, Tracker>,
    registry: TrackerPluginRegistry,
  ): HakoRepository =
    HakoRepository(
      database = database,
      driver = driver,
      tokenStore = tokenStore,
      scheduler = scheduler,
      plugins = registry,
      trackers = trackers,
    )

  /**
   * AC-5 to AC-8: the add journey's searches and its one write, on the same tokens and repository
   * the sync layer uses.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideItemSetup(
    trackers: Map<TrackerId, Tracker>,
    tokenStore: TokenStore,
    repository: HakoRepository,
  ): ItemSetup = ItemSetup(trackers, tokenStore, repository)

  /**
   * AC-19: the Bangumi collection read the import needs is on the client, not on `:core`'s
   * [com.azusachino.hako.core.model.Tracker] interface (a trackers-only operation), so the import
   * job takes it through this one adapter.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideImportSource(
    bangumi: BangumiTracker,
    bangumiSession: BangumiSession,
  ): ImportSource =
    object : ImportSource {
      override suspend fun collected(token: String): TrackerResult<List<Collected>> =
        bangumiSession.grant.withToken(token) { bangumi.collected(it) }

      override suspend fun platform(token: String, remoteId: String): TrackerResult<String> =
        bangumiSession.grant.withToken(token) { bangumi.platform(it, remoteId) }
    }

  /** AC-19 to AC-21: one import run, on the repository and tokens everything else uses. */
  @SingleIn(AppScope::class)
  @Provides
  fun provideImportJob(
    source: ImportSource,
    trackers: Map<TrackerId, Tracker>,
    tokenStore: TokenStore,
    repository: HakoRepository,
  ): ImportJob = ImportJob(source, trackers, tokenStore, repository)

  /**
   * AC-81: persists the app's night mode through [UiModeManager.setApplicationNightMode] (API 31+)
   * so the system chooses the right `values` / `values-night` launch theme before the process runs.
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideAppNightMode(application: Application): AppNightMode = AppNightMode { mode ->
    application.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
  }

  /** AC-55: the drain, the pull and the automatic backup, all built from this graph. */
  @Provides
  fun provideWorkerFactory(
    repository: HakoRepository,
    library: BackupLibrary,
    settings: SettingsStore,
    results: AutoBackupResultStore,
    folders: AutoBackupFolders,
  ): HakoWorkerFactory = HakoWorkerFactory(repository, library, settings, results, folders)

  /**
   * AC-1 to AC-4: the Accounts screen's sign-in logic. The AniList client id is gitignored
   * `local.properties`'s `hako.anilist.clientId`, which reaches here through `BuildConfig`; absent,
   * the OAuth button is disabled and token paste still works. AC-39: Bangumi's flow arrives whole,
   * as [BangumiSession].
   */
  @SingleIn(AppScope::class)
  @Provides
  fun provideAccountSignIn(
    trackers: Map<TrackerId, Tracker>,
    tokenStore: TokenStore,
    repository: HakoRepository,
    bangumiSession: BangumiSession,
    hardcoverSession: HardcoverSession,
  ): AccountSignIn =
    AccountSignIn(
      trackers = trackers,
      tokenStore = tokenStore,
      repository = repository,
      aniListClientId = BuildConfig.ANILIST_CLIENT_ID,
      bangumi = bangumiSession,
      hardcover = hardcoverSession,
    )
}
