package com.azusachino.hako.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.azusachino.hako.settings.Settings
import com.azusachino.hako.settings.toSettings
import com.azusachino.hako.settings.writeTo

/**
 * AC-52, AC-53 and AC-54: the settings' half of a backup file. The document holds `settings` as a
 * map of preference name to its value as text; this object is the only place that map is written or
 * read, so the encoding is one rule instead of a serializer's default.
 *
 * The keys are not copied here. Both directions go through the settings store's own mapping —
 * [writeTo] out and [toSettings] back — so a preference added to the model travels without an edit
 * to this file, and the set of keys a document may carry is read off the model itself
 * ([knownTypes]) rather than restated. That is also what makes [onlyKnown] a real check: a key this
 * build's [Settings] does not know is dropped on the way into a document and dropped again on the
 * way back out of one, so a file written by a later version cannot put a key an earlier one does
 * not read into its preference store.
 *
 * Encoding, per value type the store writes:
 *
 * | Stored as     | In the document      |
 * |---------------|----------------------|
 * | `String`      | the value, unchanged |
 * | `Boolean`     | `true` or `false`    |
 * | `Int`         | decimal              |
 * | `Set<String>` | joined by `,`        |
 *
 * A set's separator is safe because the only set the model holds is a set of tracker names, and a
 * name carries no comma. A value that does not parse as the type the model stores today — a file
 * edited by hand, or a preference whose type changed between versions — is dropped, which leaves
 * that one key at its default rather than refusing the whole restore.
 */
object BackupSettings {

  /** AC-53: the preferences as the document carries them, only the keys [Settings] knows. */
  fun toDocument(settings: Settings): Map<String, String> =
    onlyKnown(
      mutablePreferencesOf()
        .also { settings.writeTo(it) }
        .asMap()
        .entries
        .associate { (key, value) -> key.name to text(value) },
    )

  /**
   * AC-54: the document's `settings` back as the model; a key this build does not know is dropped.
   */
  fun fromDocument(values: Map<String, String>): Settings =
    preferencesOf(onlyKnown(values)).toSettings()

  /**
   * AC-53 and AC-54's one rule, both ways: [values] reduced to the preference names [Settings]
   * describes today. Every other key is dropped here, before it can reach a file or the store.
   */
  fun onlyKnown(values: Map<String, String>): Map<String, String> = values.filterKeys { name ->
    name in knownTypes
  }

  /** The type each stored value is written as; a value outside this list is a mapping bug. */
  private enum class SettingType {
    STRING,
    BOOLEAN,
    INT,
    STRING_SET,
  }

  /**
   * The names and types the model stores today, read off the model's own writer rather than listed
   * here. The folder probe is what makes `backup.folder` visible: [writeTo] removes that key when
   * no folder is picked, so the defaults alone would not show the key at all. Every other key is
   * present in the defaults' map as it is.
   */
  private val knownTypes: Map<String, SettingType> by lazy {
    mutablePreferencesOf()
      .also { Settings(autoBackupFolder = FOLDER_PROBE).writeTo(it) }
      .asMap()
      .entries
      .associate { (key, value) -> key.name to typeOf(value) }
  }

  private fun typeOf(value: Any): SettingType =
    when (value) {
      is String -> SettingType.STRING
      is Boolean -> SettingType.BOOLEAN
      is Int -> SettingType.INT
      is Set<*> -> SettingType.STRING_SET
      else -> error("A settings value of ${value::class.simpleName} has no backup encoding")
    }

  private fun text(value: Any): String =
    when (value) {
      is String -> value
      is Boolean -> value.toString()
      is Int -> value.toString()
      is Set<*> -> value.joinToString(SEPARATOR)
      else -> error("A settings value of ${value::class.simpleName} has no backup encoding")
    }

  private fun preferencesOf(values: Map<String, String>): MutablePreferences {
    val preferences = mutablePreferencesOf()
    for ((name, type) in knownTypes) {
      val stored = values[name] ?: continue
      when (type) {
        SettingType.STRING -> preferences[stringPreferencesKey(name)] = stored
        SettingType.BOOLEAN ->
          stored.toBooleanStrictOrNull()?.let { preferences[booleanPreferencesKey(name)] = it }
        SettingType.INT -> stored.toIntOrNull()?.let { preferences[intPreferencesKey(name)] = it }
        SettingType.STRING_SET ->
          preferences[stringSetPreferencesKey(name)] =
            stored.split(SEPARATOR).filter { it.isNotEmpty() }.toSet()
      }
    }
    return preferences
  }

  /** A set's separator inside the document's text value. */
  private const val SEPARATOR = ","

  /** A value that makes [writeTo] write the folder key, so [knownTypes] sees its type. */
  private const val FOLDER_PROBE = "probe"
}
