package dev.icode.mobile.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.OptionEnd
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.HeardLanguage
import dev.icode.mobile.domain.voice.HeardLanguages
import dev.icode.mobile.domain.voice.HeardRegions
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.VoiceRows
import dev.icode.mobile.domain.voice.languageName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one language of voice: the [phone]'s own first, then all others, found by any of their names; one as a country
 * speaks it stands under them once it is searched for. Where this phone listens, [rows] says what each would take.
 */
@Composable
internal fun LanguageSheet(tag: String, phone: String, rows: VoiceRows, onClose: () -> Unit, onChoose: (String?) -> Unit) {
    val own = SpeechRules.languageCode(phone)
    // "en-GB" chosen on a phone in "en-US" is an answer of its own; the phone's tag is its language.
    val region = tag.takeIf { it != phone && '-' in it }
    val chosen = SpeechRules.languageCode(tag).takeIf { region == null }
    val all = remember(phone, region) {
        listOf(HeardLanguage(own, languageName(phone), "Your phone's language")) + listOfNotNull(region?.let { HeardRegions.of(it, phone) }) + HeardLanguages.beside(phone)
    }
    val regions by produceState(emptyList<HeardLanguage>(), phone) { value = withContext(Dispatchers.Default) { HeardRegions.all(phone) } }
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(query, all, regions) { (HeardLanguages.find(query, all) + HeardRegions.find(query, regions)).distinctBy { it.code } }
    // It opens where the chosen one is.
    val list = rememberLazyListState((all.indexOfFirst { it.code == chosen } - 1).coerceAtLeast(0))
    IcodeAskSheet("Your language", "What you speak to iCode", onClose, face = { Face(PearState.Listening) }, tall = true) {
        IcodeTextField(
            query,
            {
                query = it
                list.requestScrollToItem(0)
            },
            Modifier.fillMaxWidth(), placeholder = "Search languages", leadingIcon = Icons.Outlined.Search, textStyle = IcodeType.Body,
        )
        if (found.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Not found", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                    Text("Try its English name.", style = IcodeType.Small)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), list, verticalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
                items(found, key = { it.code }) { language ->
                    IcodeOption(
                        language.name, language.known.takeIf { it != language.name }.orEmpty(), language.code == (region ?: chosen), { onChoose(language.code.takeIf { it != own }) },
                        end = { if ('-' !in language.code) rows.takes(language.code)?.let { OptionEnd(it, good = it == VoiceRows.READY) } },
                    )
                }
            }
        }
    }
}
