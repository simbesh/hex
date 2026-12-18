package ly.anoma.hex

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class LabsFilter(query: String) {
    private val terms = query.split(Regex("[\\s-]+")).filter(String::isNotEmpty)

    fun matches(labels: List<String>) = terms.all { term ->
        labels.any { it.contains(term, ignoreCase = true) }
    }
}

/** A setting and its dependent controls stay together. Only static labels are searchable,
 * never the user's signature, learned corrections or other personal content. */
internal class LabSection(val heading: Int?) {
    class Item(val labels: IntArray, val content: @Composable () -> Unit)
    val items = mutableListOf<Item>()

    fun item(vararg labels: Int, content: @Composable () -> Unit) {
        items.add(Item(labels, content))
    }

    fun toggle(title: Int, detail: Int, on: Boolean, noteLines: Int = 2, change: (Boolean) -> Unit) {
        item(title, detail) {
            Toggle(stringResource(title), stringResource(detail), on, noteLines = noteLines, change = change)
        }
    }
}

internal class LabSections {
    val sections = mutableListOf<LabSection>()
    fun section(heading: Int? = null, build: LabSection.() -> Unit) {
        sections.add(LabSection(heading).apply(build))
    }
}

@Composable
internal fun LabsPage(query: String, pinFilter: Boolean, change: (String) -> Unit, build: LabSections.() -> Unit) {
    val hint = stringResource(R.string.labs_filter)
    val ink = colorResource(R.color.ink)
    Card {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_action_search), null, Modifier.size(21.dp),
                colorFilter = ColorFilter.tint(colorResource(R.color.quiet)))
            BasicTextField(value = query, onValueChange = change, singleLine = true,
                modifier = Modifier.weight(1f).semantics { contentDescription = hint },
                textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
                cursorBrush = SolidColor(ink),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Label(hint, muted = true)
                        field()
                    }
                })
            if (query.isNotEmpty()) Action(stringResource(R.string.home_clear)) { change("") }
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(query) { scroll.scrollTo(0) }
    val filter = LabsFilter(query)
    val context = LocalContext.current
    val sections = LabSections().apply(build).sections
    val results = if (pinFilter) Modifier.verticalScroll(scroll) else Modifier
    Column(results, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var empty = true
        for (section in sections) {
            val heading = section.heading?.let { stringResource(it) }
            val matches = section.items.filter { item ->
                query.isBlank() || filter.matches(listOfNotNull(heading) + item.labels.map { context.getString(it) })
            }
            if (matches.isEmpty()) continue
            empty = false
            key(section.heading) {
                if (heading != null) Label(heading, muted = true, size = 14, mod = Modifier.padding(start = 16.dp))
                Card {
                    matches.forEachIndexed { index, item ->
                        key(item.labels.first()) {
                            if (index > 0) Rule()
                            item.content()
                        }
                    }
                }
            }
        }
        if (empty) Label(stringResource(R.string.labs_filter_empty), muted = true, lines = Int.MAX_VALUE,
            mod = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}
