// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.core.model.LanguageChoice
import io.github.rexstarbsv.simplysats.ui.languageName

/** The language the gallery shows its entries in. Debug only, kept apart from the app's own setting. */
object GalleryLanguage {
    private const val FILE = "gallery_settings"
    private const val KEY = "language"

    fun load(context: Context): LanguageChoice =
        LanguageChoice.fromTag(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))

    fun save(context: Context, choice: LanguageChoice) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, choice.tag).apply()
    }

    /** The value of the `--es lang` extra: a tag such as de or zh-CN, or system. Null when it is not one. */
    fun fromExtra(value: String): LanguageChoice? =
        if (value == "system") LanguageChoice.SYSTEM else LanguageChoice.values().firstOrNull { it.tag == value }
}

/** The gallery index: a language picker (the eight languages and the phone's own) over the list of every entry. */
@Composable
fun GalleryIndex(current: LanguageChoice, onLanguage: (LanguageChoice) -> Unit, onOpen: (String, String?) -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.padding(16.dp)) {
            item { Text("Gallery: language", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground) }
            items(LanguageChoice.values().toList()) { choice ->
                Row(
                    Modifier.fillMaxWidth().clickable { onLanguage(choice) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = choice == current, onClick = { onLanguage(choice) })
                    Text(languageName(choice), color = MaterialTheme.colorScheme.onBackground)
                }
            }
            item {
                Text(
                    "Entries (opened in the language above)",
                    Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            items(GalleryEntries.all) { (route, state) ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(route, state) }.padding(vertical = 6.dp)) {
                    Text(route + " " + (state ?: "-"), color = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
    }
}
