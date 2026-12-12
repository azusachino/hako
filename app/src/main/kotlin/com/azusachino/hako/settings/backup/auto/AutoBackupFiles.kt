package com.azusachino.hako.settings.backup.auto

/**
 * AC-55's retention bound, as one rule: the automatic backup writes files named
 * `hako-backup-<date>.json`, keeps the newest N of them, and touches nothing else in the folder —
 * the owner may be keeping other files beside them, and a bug in a retention count must never be
 * the reason one of those disappears.
 *
 * The order is the name's own: the date in `hako-backup-YYYY-MM-DD.json` sorts lexically in time
 * order, so "newest N" needs no file read and no clock. A second run on the same day is written to
 * the same name, and the Storage Access Framework answers with a numbered copy, which sorts beside
 * its original and holds the same document, so either one being kept is the newest.
 */

/** AC-55: the one name an automatic backup is written as, and the only names retention deletes. */
private val AUTO_BACKUP_NAME: Regex = Regex("""hako-backup-.+\.json""")

/** AC-55: whether [name] is a file this app's automatic backup wrote. */
fun isAutoBackupName(name: String): Boolean = AUTO_BACKUP_NAME.matches(name)

/**
 * AC-55: the names in the folder to delete, so only the newest [keep] backups survive. A name that
 * is not an automatic backup is never in the answer, whatever it sorts like: everything the owner
 * keeps beside them stays. A [keep] below one deletes nothing, because the chooseable counts are 1,
 * 3, 5 and 10 and a bound of zero would be a wipe.
 */
fun namesBeyondNewest(names: List<String>, keep: Int): List<String> =
  names.filter(::isAutoBackupName).sortedDescending().drop(keep.coerceAtLeast(0))
