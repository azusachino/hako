package com.azusachino.hako.ui.components

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.azusachino.hako.core.model.PeriodFilter
import com.azusachino.hako.core.model.Season

/**
 * AC-91 and AC-96's period menu, shared by Explore and Collection: *Any time*, then only the years
 * it is handed, newest first, then *No date* when [offerNoDate] and some work carries none.
 * Choosing a year either shows that year's *All year* and four seasons ([offerSeasons], Explore and
 * Collection's *Anime* kind) or — for any other kind in Collection — applies the year at once.
 */
@Composable
fun PeriodDropdownMenu(
  expanded: Boolean,
  period: PeriodFilter?,
  years: List<Int>,
  offerSeasons: Boolean,
  offerNoDate: Boolean,
  tagPrefix: String,
  onDismiss: () -> Unit,
  onSelect: (PeriodFilter?) -> Unit,
) {
  // A fresh menu opens on the years; the submenu is only for the year just picked.
  var chosenYear by remember(expanded) { mutableStateOf<Int?>(null) }
  DropdownMenu(
    expanded = expanded,
    onDismissRequest = {
      chosenYear = null
      onDismiss()
    },
  ) {
    val year = chosenYear
    if (year == null) {
      DropdownMenuItem(
        text = { Text(text = "Any time", color = selectedColor(period == null)) },
        onClick = {
          chosenYear = null
          onSelect(null)
        },
        modifier = Modifier.testTag("$tagPrefix.anyTime"),
      )
      years.forEach { option ->
        DropdownMenuItem(
          text = {
            Text(
              text = option.toString(),
              color = selectedColor(period == PeriodFilter.Year(option)),
            )
          },
          onClick = {
            if (offerSeasons) {
              chosenYear = option
            } else {
              chosenYear = null
              onSelect(PeriodFilter.Year(option))
            }
          },
          modifier = Modifier.testTag("$tagPrefix.year.$option"),
        )
      }
      if (offerNoDate) {
        DropdownMenuItem(
          text = { Text(text = "No date", color = selectedColor(period == PeriodFilter.NoDate)) },
          onClick = {
            chosenYear = null
            onSelect(PeriodFilter.NoDate)
          },
          modifier = Modifier.testTag("$tagPrefix.noDate"),
        )
      }
    } else {
      DropdownMenuItem(
        text = {
          Text(
            text = "All year",
            color = selectedColor(period == PeriodFilter.Year(year)),
          )
        },
        onClick = {
          chosenYear = null
          onSelect(PeriodFilter.Year(year))
        },
        modifier = Modifier.testTag("$tagPrefix.allYear"),
      )
      Season.entries.forEach { season ->
        val option = PeriodFilter.Year(year, season)
        DropdownMenuItem(
          text = { Text(season.label, color = selectedColor(period == option)) },
          onClick = {
            chosenYear = null
            onSelect(option)
          },
          modifier = Modifier.testTag("$tagPrefix.season.${season.name}"),
        )
      }
      DropdownMenuItem(
        text = { Text("Years") },
        onClick = { chosenYear = null },
        modifier = Modifier.testTag("$tagPrefix.years"),
      )
    }
  }
}

/** Kazumi's selected menu item: `primary` text, everyone else the theme's own. */
@Composable
internal fun selectedColor(selected: Boolean): Color =
  if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified
