package com.azusachino.hako.core.sync

import com.azusachino.hako.core.activity.Action
import com.azusachino.hako.core.activity.ActivityLog
import com.azusachino.hako.core.model.Item
import com.azusachino.hako.core.model.Kind
import com.azusachino.hako.core.model.Link
import com.azusachino.hako.core.model.OwedWrite
import com.azusachino.hako.core.model.RemoteEntry
import com.azusachino.hako.core.model.Status
import com.azusachino.hako.core.model.Titles
import com.azusachino.hako.core.model.TrackerId
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rule 14's six guards (AC-68): an unlinked pulled entry auto-links silently **if and only if**
 * every guard holds; anything else is triage. One named test per guard, plus the happy merge.
 */
class AutoMergeTest {

  private val items = listOf(book(progress = 0, isbn = "9784041010000"))

  // Guard 1: exact Kind match — a pulled Book entry never merges into an Anime item of the same
  // name. The item carries the entry's title and no conflicting ISBN, so the kind alone decides;
  // under the owner's auto-import the decision is no longer triage but the entry's own new item —
  // what the guard pins is that no link onto the mismatched item is ever made.
  @Test
  fun guard01_aKindMismatchNeverLinksAndTheEntryCreatesItsOwnItem() {
    val anime =
      listOf(
        Item(
          id = "a1",
          kind = Kind.ANIME,
          statusChangedAt = T0,
          titles = Titles(original = "Placeholder Novel"),
        ),
      )
    val entry = entry()

    val decisions =
      AutoMerge.plan(anime, TrackerId.HARDCOVER, Kind.BOOK, listOf(entry), ignored = emptySet())

    val created = decisions.single() as AutoMergeDecision.Create
    assertEquals("remote-3", created.entry.remoteId)
  }

  // Guard 2: the item has no existing link for that plugin — and its create form keeps the entry
  // from duplicating a work the pulling plugin already tracks: with the slot taken and the entry
  // matching by ISBN, the entry is that tracker's own second entry for a tracked work, so triage.
  @Test
  fun guard02_aTakenPluginSlotFallsToTriage() {
    val linked =
      listOf(
        book(progress = 0, isbn = "9784041010000", links = listOf(link(TrackerId.HARDCOVER))),
      )

    val decisions =
      AutoMerge.plan(linked, TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Triage)
  }

  // Guard 3: (plugin, remoteId) is not marked ignored in the inbox.
  @Test
  fun guard03_anIgnoredEntryFallsToTriage() {
    val ignored = setOf(TrackerId.HARDCOVER to "remote-3")

    val decisions = AutoMerge.plan(items, TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), ignored)

    assertTrue(decisions.single() is AutoMergeDecision.Triage)
  }

  // Guard 4a: both sides carry ISBNs, and different ISBNs disqualify title matching, so Volume 1
  // and Volume 2 of the same name never merge — under the owner's auto-import the second volume
  // is not triage either but its own item, which is what a second volume is.
  @Test
  fun guard04_conflictingIsbnsNeverLinkAndTheOtherVolumeCreatesItsOwnItem() {
    val otherVolume = entry(isbn = "9784049999999", title = "Placeholder Novel")

    val decisions =
      AutoMerge.plan(items, TrackerId.HARDCOVER, Kind.BOOK, listOf(otherVolume), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Create)
  }

  // Guard 4b: title matching also requires a compatible total, so a 12-episode TV series never
  // auto-merges with a 1-episode OVA sharing a base alias — the OVA founds its own item instead.
  @Test
  fun guard04_anIncompatibleTotalNeverLinksAndTheOvaCreatesItsOwnItem() {
    val tv =
      listOf(
        Item(
          id = "a1",
          kind = Kind.ANIME,
          statusChangedAt = T0,
          total = 12,
          titles = Titles(original = "Placeholder Series"),
        ),
      )
    val ova =
      RemoteEntry(
        remoteId = "remote-3",
        status = Status.PLANNING,
        progress = null,
        updatedAt = T0,
        title = "Placeholder Series",
        total = 1,
      )

    val decisions = AutoMerge.plan(tv, TrackerId.ANILIST, Kind.ANIME, listOf(ova), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Create)
  }

  // Guard 5: exactly one local item may match.
  @Test
  fun guard05_twoMatchingLocalItemsFallToTriage() {
    val twins =
      listOf(
        book(progress = 0, isbn = "9784041010000", id = "b1"),
        book(progress = 0, isbn = "9784041010000", id = "b2"),
      )

    val decisions =
      AutoMerge.plan(twins, TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Triage)
  }

  // Guard 2's create form, in the shape a pull really delivers it: the owner's item already links
  // this plugin at another entry of the same work (ISBN decides), so this entry — which the batch
  // filter cannot have removed, its remote id differing — creates no duplicate; it is triage.
  @Test
  fun rule14_anEntryForAWorkAlreadyTrackedOnItsPluginNeverCreates() {
    val tracked =
      listOf(
        book(
          progress = 0,
          isbn = "9784041010000",
          links = listOf(Link(TrackerId.HARDCOVER, "remote-1")),
        ),
      )
    val secondEntry = entry(remoteId = "remote-7")

    val decisions =
      AutoMerge.plan(tracked, TrackerId.HARDCOVER, Kind.BOOK, listOf(secondEntry), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Triage)
  }

  // Guard 6: exactly one remote candidate in the batch may match the item.
  @Test
  fun guard06_twoMatchingRemoteCandidatesFallToTriage() {
    val batch = listOf(entry(remoteId = "remote-3"), entry(remoteId = "remote-4"))

    val decisions = AutoMerge.plan(items, TrackerId.HARDCOVER, Kind.BOOK, batch, emptySet())

    assertEquals(2, decisions.size)
    assertTrue(decisions.all { it is AutoMergeDecision.Triage })
  }

  @Test
  fun rule14_allSixGuardsHoldAndTheEntryAutoLinks() {
    val decisions =
      AutoMerge.plan(items, TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), emptySet())

    val linked = decisions.single() as AutoMergeDecision.Link
    assertEquals("remote-3", linked.entry.remoteId)
    assertEquals("b1", linked.item.id)
  }

  // The owner's auto-import rule: an entry failing guard 5 with *zero* local candidates is not
  // triage any more — it becomes its own local item (linked, born confirmed), so only the truly
  // ambiguous entries ask for review.
  @Test
  fun rule14_anEntryMatchingNoLocalItemCreatesItsOwnItem() {
    val decisions =
      AutoMerge.plan(emptyList(), TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), emptySet())

    val created = decisions.single() as AutoMergeDecision.Create
    assertEquals("remote-3", created.entry.remoteId)
  }

  // Guard 6's create form: two entries of one batch matching each other are one work twice, and
  // creating both would duplicate it — both fall to triage instead.
  @Test
  fun rule14_twoBatchEntriesOfOneWorkFallToTriageInsteadOfCreatingTwice() {
    val batch =
      listOf(
        entry(remoteId = "remote-3", isbn = null),
        entry(remoteId = "remote-4", isbn = null),
      )

    val decisions = AutoMerge.plan(emptyList(), TrackerId.HARDCOVER, Kind.BOOK, batch, emptySet())

    assertTrue(decisions.all { it is AutoMergeDecision.Triage })
  }

  // Two unrelated works in one batch are not ambiguity: each creates its own item.
  @Test
  fun rule14_twoDistinctWorksInTheBatchEachCreateTheirOwnItem() {
    val batch =
      listOf(
        entry(remoteId = "remote-3", isbn = null, title = "Placeholder Novel"),
        entry(remoteId = "remote-4", isbn = null, title = "Another Novel Entirely"),
      )

    val decisions = AutoMerge.plan(emptyList(), TrackerId.HARDCOVER, Kind.BOOK, batch, emptySet())

    assertEquals(2, decisions.size)
    assertTrue(decisions.all { it is AutoMergeDecision.Create })
  }

  // Guard 3 guards the create branch too: an ignored entry with no local match stays triage.
  @Test
  fun rule14_anIgnoredEntryNeverCreatesItsOwnItem() {
    val ignored = setOf(TrackerId.HARDCOVER to "remote-3")

    val decisions =
      AutoMerge.plan(emptyList(), TrackerId.HARDCOVER, Kind.BOOK, listOf(entry()), ignored)

    assertTrue(decisions.single() is AutoMergeDecision.Triage)
  }

  @Test
  fun rule14_anExactNormalizedTitleMatchAlsoAutoLinksWhenNoIsbnIsKnown() {
    val noIsbnItem =
      listOf(
        Item(
          id = "b1",
          kind = Kind.BOOK,
          statusChangedAt = T0,
          titles = Titles(original = "Placeholder Novel", english = "Placeholder Novel"),
        ),
      )
    val titled =
      RemoteEntry(
        remoteId = "remote-3",
        status = Status.PLANNING,
        progress = null,
        updatedAt = T0,
        title = "placeholder   novel",
      )

    val decisions =
      AutoMerge.plan(noIsbnItem, TrackerId.HARDCOVER, Kind.BOOK, listOf(titled), emptySet())

    assertTrue(decisions.single() is AutoMergeDecision.Link)
  }

  @Test
  fun ac68_theLinkDecisionHydratesThroughRules6To8FansOutAndLogsNothing() {
    // AC-68's second half: a Link decision is not the end — the entry links onto the item and
    // merges through rules 6 to 8, the merge fans out onto the other link (rule 8), and the
    // silent hydration appends zero activity rows (rule 13).
    val before =
      state(
        book(
          progress = 1,
          isbn = "9784041010000",
          links =
            listOf(
              link(
                TrackerId.BANGUMI,
                confirmed = remote(TrackerId.BANGUMI, status = Status.PLANNING),
              ),
            ),
        ),
      )
    val decision =
      AutoMerge.plan(
          before.items,
          TrackerId.HARDCOVER,
          Kind.BOOK,
          listOf(entry(status = Status.CURRENT, progress = 5, updatedAt = T1)),
          emptySet(),
        )
        .single() as AutoMergeDecision.Link

    val hydrated = SyncEngine.hydrate(before, TrackerId.HARDCOVER, decision, T1)

    val merged = hydrated.item("b1")!!
    // Rules 6 and 7: the just-read entry's progress and status are adopted.
    assertEquals(5, merged.progress)
    assertEquals(Status.CURRENT, merged.status)
    // Rule 9: the hydrated link confirmed the entry and owes nothing back to it.
    assertNull(merged.link(TrackerId.HARDCOVER)!!.owed)
    // Rule 8: the other link's confirmed state now differs, so the merge fans out onto it.
    assertEquals(
      OwedWrite(status = Status.CURRENT, progress = 5),
      merged.link(TrackerId.BANGUMI)!!.owed,
    )
    // Rule 13: the silent hydration appends zero activity rows.
    assertTrue(ActivityLog.log(Action.SilentHydration, before, hydrated, T1).isEmpty())
  }

  /**
   * AC-58's link rule: the link is an import moment, so the linked item's `updatedAt` takes the
   * entry's own time — not the pull's instant, whatever their order — and `statusChangedAt` moves
   * with the adopted status (rule 7) at the same entry time.
   */
  @Test
  fun ac58_aLinkedItemTakesTheLinkedEntrysTimeNotThePulls() {
    val before =
      state(
        book(
          progress = 1,
          isbn = "9784041010000",
          links =
            listOf(
              link(
                TrackerId.BANGUMI,
                confirmed = remote(TrackerId.BANGUMI, status = Status.PLANNING),
              ),
            ),
        ),
      )
    val decision =
      AutoMerge.plan(
          before.items,
          TrackerId.HARDCOVER,
          Kind.BOOK,
          listOf(entry(status = Status.CURRENT, progress = 5, updatedAt = T1)),
          emptySet(),
        )
        .single() as AutoMergeDecision.Link

    // The pull runs a full step after the entry's own last update: the old stamp was the pull's
    // instant, and the item's time must be the entry's instead.
    val hydrated = SyncEngine.hydrate(before, TrackerId.HARDCOVER, decision, T2)

    val merged = hydrated.item("b1")!!
    assertEquals(T1, merged.updatedAt)
    assertEquals(T1, merged.statusChangedAt)
  }

  /**
   * AC-58's link rule with several entries: the item takes the **newest** linked entry's time —
   * here the Bangumi confirmation, later than the entry the hydration just linked — never the
   * pull's instant, which runs a step after both.
   */
  @Test
  fun ac58_aHydratedItemWithSeveralEntriesTakesTheNewestEntrysTime() {
    val before =
      state(
        book(
          progress = 1,
          isbn = "9784041010000",
          links =
            listOf(
              link(
                TrackerId.BANGUMI,
                confirmed =
                  remote(TrackerId.BANGUMI, status = Status.PLANNING, progress = 1, updatedAt = T2),
              ),
            ),
        ),
      )
    val decision =
      AutoMerge.plan(
          before.items,
          TrackerId.HARDCOVER,
          Kind.BOOK,
          listOf(entry(status = Status.CURRENT, progress = 5, updatedAt = T1)),
          emptySet(),
        )
        .single() as AutoMergeDecision.Link

    val hydrated = SyncEngine.hydrate(before, TrackerId.HARDCOVER, decision, T2.plusSeconds(60))

    val merged = hydrated.item("b1")!!
    assertEquals("the newest entry's time, not the pull's", T2, merged.updatedAt)
    // The adopted status still moves `statusChangedAt` at its own entry's time (rule 7).
    assertEquals(T1, merged.statusChangedAt)
  }

  /**
   * AC-58's guard on the link rule: an item whose last edit is newer than every entry — the owner's
   * own — is never moved backwards by a hydration.
   */
  @Test
  fun ac58_aHydrationNeverMovesUpdatedAtBackwardsOverALocalEdit() {
    val before =
      state(
        book(progress = 3, isbn = "9784041010000").copy(updatedAt = T2),
      )
    val decision =
      AutoMerge.plan(
          before.items,
          TrackerId.HARDCOVER,
          Kind.BOOK,
          listOf(entry(status = Status.CURRENT, progress = 5, updatedAt = T0)),
          emptySet(),
        )
        .single() as AutoMergeDecision.Link

    val hydrated = SyncEngine.hydrate(before, TrackerId.HARDCOVER, decision, T1)

    assertEquals("the owner's edit stands", T2, hydrated.item("b1")!!.updatedAt)
  }

  private fun book(
    progress: Int,
    isbn: String,
    id: String = "b1",
    links: List<Link> = emptyList(),
  ): Item =
    Item(
      id = id,
      kind = Kind.BOOK,
      statusChangedAt = T0,
      progress = progress,
      links = links,
      isbn = isbn,
      titles = Titles(original = "Placeholder Novel"),
    )

  private fun entry(
    remoteId: String = "remote-3",
    isbn: String? = "9784041010000",
    title: String = "Placeholder Novel",
    status: Status = Status.PLANNING,
    progress: Int? = null,
    updatedAt: Instant = T0,
  ): RemoteEntry =
    RemoteEntry(
      remoteId = remoteId,
      status = status,
      progress = progress,
      updatedAt = updatedAt,
      title = title,
      isbn = isbn,
    )
}
