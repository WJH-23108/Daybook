package com.daybook.journal.feature.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.daybook.journal.R
import com.daybook.journal.core.ui.DaybookTopAppBar
import com.daybook.journal.core.designsystem.DaybookSpacing
import com.daybook.journal.core.ui.EmptyState
import com.daybook.journal.core.ui.ImageViewer
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.core.util.LocalImages
import com.daybook.journal.core.util.Sharing
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.JournalImage

/** 随机回顾：只读地把一篇旧日记摊开给你看。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    onOpenEntry: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReviewViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = state.detail
    val context = LocalContext.current
    var viewingImage by remember { mutableStateOf<JournalImage?>(null) }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DaybookTopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_ph_arrow_left),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                title = { Text(stringResource(R.string.review_title)) },
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = DaybookSpacing.screenHorizontal,
                        vertical = 12.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = viewModel::shuffle,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.review_shuffle)) }

                Button(
                    onClick = { detail?.let { onOpenEntry(it.entry.id) } },
                    enabled = detail != null,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.review_open)) }
            }
        },
    ) { innerPadding ->
        when {
            state.isLoading -> Box(modifier = Modifier.fillMaxSize().padding(innerPadding))

            detail == null -> EmptyState(
                title = stringResource(R.string.review_empty_title),
                subtitle = stringResource(R.string.review_empty_subtitle),
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )

            else -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DaybookSpacing.screenHorizontal),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    detail.entry.moodGlyph()?.let { glyph ->
                        Text(text = glyph, style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        text = "  ${DayKeys.formatDate(detail.entry.dayKey)} · " +
                            DayKeys.formatTime(detail.entry.createdAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(modifier = Modifier.padding(top = 16.dp, bottom = 32.dp)) {
                    detail.blocks.forEach { block ->
                        ReadOnlyBlock(
                            block = block,
                            image = (block as? EntryBlock.Image)?.let { detail.images[it.imageId] },
                            onImageClick = { viewingImage = it },
                        )
                    }
                }
            }
        }
    }

    viewingImage?.let { image ->
        ImageViewer(
            image = image,
            onDismiss = { viewingImage = null },
            onShare = {
                Sharing.shareImages(
                    context = context,
                    files = listOf(LocalImages.file(context, image.fileName)),
                    chooserTitle = context.getString(R.string.action_share),
                )
            },
        )
    }
}

@Composable
private fun ReadOnlyBlock(
    block: EntryBlock,
    image: JournalImage?,
    onImageClick: (JournalImage) -> Unit,
) {
    val context = LocalContext.current
    when (block) {
        is EntryBlock.Text -> if (block.text.isNotBlank()) {
            Text(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }

        is EntryBlock.Image -> if (image != null) {
            val ratio = (image.width.toFloat() / image.height.toFloat()).coerceIn(0.6f, 2.4f)
            AsyncImage(
                model = remember(image.id) { LocalImages.file(context, image.fileName) },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .aspectRatio(ratio)
                    .clip(MaterialTheme.shapes.small)
                    // 回顾页的图片也能点开看大图
                    .clickable { onImageClick(image) },
            )
        }
    }
}
