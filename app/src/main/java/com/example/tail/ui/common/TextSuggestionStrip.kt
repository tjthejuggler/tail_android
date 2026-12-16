package com.example.tail.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.TextSuggestionEngine

/**
 * In-app autocomplete strip for the AI MEAL INPUT.
 *
 * Shows up to [maxChips] suggestions for the current [query] as tappable
 * chips directly under the description box. Tapping a chip calls [onPick]
 * with the FULL past description so it is filled into the box (still
 * editable, then "Parse with AI" submits it the normal way).
 *
 * ## "Jumpstart"
 * With an EMPTY query the strip is NOT hidden — it shows the most recent
 * descriptions (recency-weighted) so the feature is useful the instant the
 * dialog opens, before the user has typed anything. A "Recent" header makes
 * the empty-query mode obvious; once typing starts it switches to "Matches".
 *
 * ## Matching
 * Powered by [TextSuggestionEngine]: words-in-common matching (a query word
 * matches anywhere inside any entry word — "burger" finds "cheeseburger",
 * "Burger King lunch"), every query word must match, ranked recency-first.
 * Matched words inside a chip are bolded in the primary colour.
 *
 * Descriptions already logged today ([todayTexts]) are de-prioritised (moved
 * to the end) rather than hidden, so a repeated meal is still one tap away.
 */
@Composable
fun TextSuggestionStrip(
    query: String,
    history: List<TextSuggestionEngine.HistoryEntry>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    todayTexts: List<String> = emptyList(),
    maxChips: Int = 8
) {
    if (history.isEmpty()) return

    // Pure, in-memory computation — recomputed only when inputs change.
    val suggestions = remember(query, history, todayTexts) {
        val todayLower = todayTexts
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        val q = query.trim().lowercase()
        TextSuggestionEngine.suggest(
            history = history,
            query = query,
            limit = maxChips + todayLower.size   // headroom before de-prioritising
        )
            // Hide a suggestion that is EXACTLY what is currently typed (nothing
            // to add) and push today's already-logged texts to the back.
            .filter { it.text.trim().lowercase() != q }
            .sortedBy { if (it.text.trim().lowercase() in todayLower) 1 else 0 }
            .take(maxChips)
    }
    if (suggestions.isEmpty()) return

    val isRecentMode = query.isBlank()

    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (isRecentMode) "Recent — tap to fill" else "Matches — tap to fill",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${suggestions.size}",
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                fontSize = 10.sp
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(suggestions, key = { it.text }) { s ->
                SuggestionChip(
                    text = s.text,
                    matchedRanges = s.matchedRanges,
                    daysAgo = s.daysAgo,
                    onClick = { onPick(s.text) }
                )
            }
        }
    }
}

/**
 * One tappable suggestion. Single line, ellipsised; the words that matched
 * the query are emphasised. A tiny relative-age hint ("2d") sits on the
 * right so the user can see WHY this one ranked first.
 */
@Composable
private fun SuggestionChip(
    text: String,
    matchedRanges: List<IntRange>,
    daysAgo: Long,
    onClick: () -> Unit
) {
    // MaterialTheme getters are @Composable — resolve the accent here and
    // hand it to the plain (non-composable) highlight builder.
    val accent = MaterialTheme.colorScheme.primary
    val highlighted = remember(text, matchedRanges, accent) { highlight(text, matchedRanges, accent) }
    Row(
        modifier = Modifier
            .background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = highlighted,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 230.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = relativeAge(daysAgo),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            fontSize = 10.sp
        )
    }
}

/** Builds the chip label with matched words emphasised. */
private fun highlight(text: String, ranges: List<IntRange>, accent: Color): AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (r in ranges) {
            if (r.first < 0 || r.last >= text.length) continue
            addStyle(
                SpanStyle(color = accent, fontWeight = FontWeight.Bold),
                r.first, r.last + 1
            )
        }
    }

/** "today" / "1d" / "3d" / "2mo" / "1y" — compact age hint for the chip. */
internal fun relativeAge(daysAgo: Long): String = when {
    daysAgo <= 0L -> "today"
    daysAgo < 60L -> "${daysAgo}d"
    daysAgo < 365L -> "${daysAgo / 30}mo"
    else -> "${daysAgo / 365}y"
}
