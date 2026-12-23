package com.msy.sylph.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.model.Installment

/** A line of a grouped chapter list: a foldable heading, or a chapter under its headings. */
internal sealed interface ChapterLine {
    val key: String
    val level: Int

    data class Group(
        val id: String,
        val title: String,
        override val level: Int,
        val count: Int,
        val read: Int,
        val open: Boolean,
    ) : ChapterLine {
        override val key get() = "group:$id"
    }

    data class Chapter(val index: Int, override val level: Int, override val key: String) : ChapterLine
}

/** How deep the chapter list may nest: off (a flat list) to all the levels the item has. */
internal const val GROUPS_OFF = 0
internal const val GROUPS_ALL = 3

/** Long runs of chapters without headings fold by this many ("1–100", "101–200" …). */
private const val RANGE = 100

/**
 * The [visible] chapters of [list] (indices, in list order) as foldable groups: first the
 * headings they sit under (an anime's seasons, a book's parts and volumes), then runs of
 * [RANGE] for long stretches, at most [depth] levels deep. A group is open when it holds
 * [resume] (where reading continues) unless [toggled] says otherwise, and the other way round.
 */
internal fun groupChapters(
    list: List<Installment>,
    visible: List<Int>,
    depth: Int,
    resume: Int?,
    toggled: Set<String>,
    isRead: (Int) -> Boolean,
): List<ChapterLine> {
    val out = ArrayList<ChapterLine>(visible.size + 8)
    fun chapters(indices: List<Int>, level: Int) {
        for (i in indices) out += ChapterLine.Chapter(i, level, list[i].key)
    }
    fun group(id: String, title: String, indices: List<Int>, level: Int, inside: () -> Unit) {
        val open = ((resume != null && resume in indices) || (resume == null && out.none { it is ChapterLine.Group && it.level == level })) xor (id in toggled)
        out += ChapterLine.Group(id, title, level, indices.size, indices.count(isRead), open)
        if (open) inside()
    }
    fun build(indices: List<Int>, level: Int, path: String) {
        if (level >= depth) return chapters(indices, level)
        val runs = indices.runsBy { list[it].sections.getOrNull(level) }
        if (runs.any { it.first != null }) {
            val seen = HashMap<String, Int>()
            for ((title, members) in runs) {
                if (title == null) {
                    build(members, level + 1, path)
                    continue
                }
                // The same heading twice (a book with two "Part One"s) stays two groups.
                val n = seen.merge(title, 1, Int::plus)!!
                val id = "$path/$title" + if (n > 1) "#$n" else ""
                group(id, title, members, level) { build(members, level + 1, id) }
            }
            return
        }
        if (indices.size <= RANGE) return chapters(indices, level)
        // Runs counted from the first chapter (1 – 100, 101 – 200 …) whichever way the list is
        // sorted: reversed, the last run is the short one at the top, not the first at the bottom.
        val base = indices.min()
        for ((_, members) in indices.runsBy { (it - base) / RANGE }) {
            val from = members.min() + 1
            val to = members.max() + 1
            group("$path/$from-$to", "$from – $to", members, level) { chapters(members, level + 1) }
        }
    }
    if (depth <= GROUPS_OFF) chapters(visible, 0) else build(visible, 0, "")
    return out
}

/** Consecutive items with the same [by] value, in order. */
private fun <T, K> List<T>.runsBy(by: (T) -> K): List<Pair<K, List<T>>> {
    val runs = ArrayList<Pair<K, MutableList<T>>>()
    for (item in this) {
        val k = by(item)
        if (runs.isNotEmpty() && runs.last().first == k) runs.last().second += item else runs += k to mutableListOf(item)
    }
    return runs
}

/** A group's heading: its name, how many it holds and how many are read; tap to fold. */
@Composable
internal fun ChapterGroupHeader(group: ChapterLine.Group, episodes: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            // All read: faded like a read chapter.
            .alpha(if (group.count > 0 && group.read >= group.count) 0.45f else 1f)
            .padding(start = 16.dp + 16.dp * group.level, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (group.open) SylphIcons.ArrowUp else SylphIcons.ArrowDown,
            contentDescription = if (group.open) "Fold ${group.title}" else "Unfold ${group.title}",
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            group.title,
            style = if (group.level == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${group.read}/${group.count}" + if (episodes) " watched" else " read",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** [title] without the group heading it starts with ("Season 2 · Episode 3" under Season 2). */
internal fun shortTitle(chapter: Installment): String {
    val section = chapter.sections.lastOrNull() ?: return chapter.title
    val prefix = "$section · "
    return if (chapter.title.startsWith(prefix) && chapter.title.length > prefix.length) chapter.title.removePrefix(prefix) else chapter.title
}
