package chimahon.novel.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun ChapterListSheet(
    viewModel: ReaderViewModel,
    onDismiss: () -> Unit,
) {
    val chapters = viewModel.document.linearSpineItems
    val toc = remember(viewModel.document) { viewModel.getFlattenedToc() }
    val useToc = toc.isNotEmpty()
    val initialIndex = remember(toc, chapters, viewModel.index) {
        if (useToc) {
            val spineIndices = toc.map { entry ->
                entry.href?.takeIf { it.isNotBlank() }?.let { viewModel.getSpineIndexForHref(it) }
            }
            val exact = spineIndices.indexOfFirst { it == viewModel.index }
            if (exact >= 0) {
                exact
            } else {
                spineIndices.indexOfLast { it != null && it < viewModel.index }.coerceAtLeast(0)
            }
        } else {
            viewModel.index.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(MR.strings.chapters),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "${if (useToc) toc.size else chapters.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 500.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                if (useToc) {
                    itemsIndexed(toc) { _, entry ->
                        val spineIndex = entry.href?.takeIf { it.isNotBlank() }?.let { viewModel.getSpineIndexForHref(it) }
                        val isCurrent = spineIndex != null && spineIndex == viewModel.index
                        val rawFragment = entry.href?.substringAfter('#', "")?.takeIf { it.isNotEmpty() }
                        val fragment = rawFragment?.let {
                            runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it)
                        }
                        ChapterRow(
                            title = entry.label,
                            isCurrent = isCurrent,
                            charCount = if (viewModel.isLocalBook && spineIndex != null) viewModel.accumulatedCharCounts[spineIndex] else null,
                            showCharCount = viewModel.isLocalBook && spineIndex != null,
                            onClick = if (spineIndex != null) {
                                {
                                    viewModel.jumpToChapter(spineIndex, fragment)
                                    onDismiss()
                                }
                            } else {
                                null
                            },
                        )
                    }
                } else {
                    itemsIndexed(chapters) { index, _ ->
                        val isCurrent = index == viewModel.index
                        val title = viewModel.getChapterTitle(index)
                            ?: viewModel.document.getChapterHref(index)
                            ?: stringResource(KMR.strings.novel_chapter_fallback, index + 1)
                        ChapterRow(
                            title = title,
                            isCurrent = isCurrent,
                            charCount = if (viewModel.isLocalBook) viewModel.accumulatedCharCounts[index] else null,
                            showCharCount = viewModel.isLocalBook,
                            onClick = {
                                viewModel.jumpToChapter(index)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterRow(
    title: String,
    isCurrent: Boolean,
    charCount: Int?,
    showCharCount: Boolean,
    onClick: (() -> Unit)?,
) {
    val eInkMode = tachiyomi.presentation.core.theme.LocalEInkMode.current
    val rowBg = when {
        !isCurrent -> null
        eInkMode -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    }
    val titleColor = when {
        !isCurrent -> MaterialTheme.colorScheme.onSurface
        eInkMode -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (rowBg != null) {
                    Modifier.background(rowBg)
                } else {
                    Modifier
                },
            )
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            )
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = if (isCurrent) {
                MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodyLarge
            },
            color = titleColor,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showCharCount) {
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = charCount?.toString() ?: "—",
                style = MaterialTheme.typography.labelMedium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
