package photosync.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyColumnItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import photosync.app.R
import photosync.app.media.ThumbnailLoader
import photosync.core.ItemState
import photosync.core.MediaItem

/** Экран «Выбор фото»: вкладки, папки, сетка по дням, выбор и действия. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen(
    library: Library?,
    thumbnails: ThumbnailLoader,
    path: List<Crumb>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onSend: (Set<Long>) -> Unit,
    onExclude: (Set<Long>) -> Unit,
    onInclude: (Set<Long>) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(PickerTab.PENDING) }
    var folder by remember { mutableStateOf<String?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(emptySet<Long>()) }

    val sendMessage = stringResource(R.string.picker_snack_sending)
    val excludedMessage = stringResource(R.string.picker_snack_excluded)
    val includedMessage = stringResource(R.string.picker_snack_included)

    fun showMessage(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.picker_title),
                path = path,
                onBack = onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (selection.isNotEmpty()) {
                SelectionPanel(
                    count = selection.size,
                    tab = tab,
                    onClear = { selection = emptySet() },
                    onSend = {
                        val ids = selection
                        selection = emptySet()
                        onSend(ids)
                        showMessage(sendMessage)
                    },
                    onExclude = {
                        val ids = selection
                        selection = emptySet()
                        onExclude(ids)
                        showMessage(excludedMessage)
                    },
                    onInclude = {
                        val ids = selection
                        selection = emptySet()
                        onInclude(ids)
                        showMessage(includedMessage)
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (library == null) {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                return@Column
            }

            val items = library.items
            val pendingCount = items.count { it.state == ItemState.PENDING }
            val excludedCount = items.count { it.state == ItemState.EXCLUDED }

            Tabs(
                tab = tab,
                pendingCount = pendingCount,
                excludedCount = excludedCount,
                onTab = { tab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            FolderChip(
                label = folder?.let { folderName(folderLabel(it)) }
                    ?: stringResource(R.string.picker_all_folders),
                onClick = { sheetOpen = true },
            )

            val filtered = filterItems(items, tab, folder)
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.picker_empty),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                } else {
                    PickerGrid(
                        items = filtered,
                        selection = selection,
                        thumbnails = thumbnails,
                        onToggle = { item ->
                            if (selectable(item)) {
                                val id = item.item.id
                                selection = if (id in selection) selection - id else selection + id
                            }
                        },
                    )
                }
            }
        }
    }

    if (sheetOpen && library != null) {
        FolderSheet(
            items = library.items,
            selected = folder,
            thumbnails = thumbnails,
            onDismiss = { sheetOpen = false },
            onSelect = {
                folder = it
                sheetOpen = false
            },
        )
    }
}

@Composable
private fun FolderChip(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.height(40.dp),
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.size(4.dp))
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(90f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderSheet(
    items: List<LibraryItem>,
    selected: String?,
    thumbnails: ThumbnailLoader,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    val groups = remember(items) { folderGroups(items) }
    val newestByFolder = remember(items) {
        items.groupBy { it.item.folder }
            .mapValues { (_, list) -> list.maxByOrNull { it.item.bestTimeMillis }?.item }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Text(
                text = stringResource(R.string.folder_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "all") {
                    FolderRow(
                        name = stringResource(R.string.picker_all_folders),
                        subtitle = pluralStringResource(
                            R.plurals.folder_files,
                            items.size,
                            items.size,
                        ),
                        leading = {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_grid),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        },
                        selected = selected == null,
                        onClick = { onSelect(null) },
                        trailing = {
                            if (selected == null) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        },
                    )
                }
                groups.forEach { (group, folders) ->
                    item(key = "header-$group") {
                        FolderGroupHeader(
                            text = stringResource(
                                if (group == FolderGroup.PHONE) {
                                    R.string.folder_group_phone
                                } else {
                                    R.string.folder_group_messengers
                                }
                            )
                        )
                    }
                    lazyColumnItems(folders, key = { it.first }) { (path, count) ->
                        val label = folderLabel(path)
                        val newest = newestByFolder[path]
                        FolderRow(
                            name = folderName(label),
                            subtitle = folderSubtitle(label, count),
                            leading = {
                                if (newest != null) {
                                    FolderThumb(media = newest, thumbnails = thumbnails)
                                } else {
                                    FolderIconPlaceholder()
                                }
                            },
                            selected = selected == path,
                            onClick = { onSelect(path) },
                            trailing = {
                                if (selected == path) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderThumb(media: MediaItem, thumbnails: ThumbnailLoader) {
    val bitmap by produceState<ImageBitmap?>(null, media.id) {
        value = thumbnails.load(media)
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
    } else {
        FolderIconPlaceholder()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tabs(
    tab: PickerTab,
    pendingCount: Int,
    excludedCount: Int,
    onTab: (PickerTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        PickerTab.PENDING to stringResource(R.string.picker_tab_pending, pendingCount),
        PickerTab.EXCLUDED to stringResource(R.string.picker_tab_excluded, excludedCount),
        PickerTab.ALL to stringResource(R.string.picker_tab_all),
    )
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        tabs.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = tab == value,
                onClick = { onTab(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                icon = {},
            ) {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun PickerGrid(
    items: List<LibraryItem>,
    selection: Set<Long>,
    thumbnails: ThumbnailLoader,
    onToggle: (LibraryItem) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val groups = remember(items, zone) { dayGroups(items, zone) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        groups.forEach { (date, dayItems) ->
            item(
                key = "day-$date",
                span = { GridItemSpan(maxLineSpan) },
            ) {
                DayTitle(date)
            }
            items(dayItems, key = { it.item.id }) { item ->
                PickerTile(
                    item = item,
                    selected = item.item.id in selection,
                    thumbnails = thumbnails,
                    onToggle = { onToggle(item) },
                )
            }
        }
    }
}

@Composable
private fun DayTitle(date: LocalDate) {
    val today = LocalDate.now()
    val label = when (date) {
        today -> stringResource(R.string.picker_today)
        today.minusDays(1) -> stringResource(R.string.picker_yesterday)
        else -> {
            val pattern = stringResource(R.string.picker_date_pattern)
            val formatter = remember(pattern) {
                DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag("ru"))
            }
            date.format(formatter)
        }
    }
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

@Composable
private fun PickerTile(
    item: LibraryItem,
    selected: Boolean,
    thumbnails: ThumbnailLoader,
    onToggle: () -> Unit,
) {
    val media = item.item
    val bitmap by produceState<ImageBitmap?>(null, media.id) {
        value = thumbnails.load(media)
    }
    val canSelect = selectable(item)
    val stateLabel = when (item.state) {
        ItemState.SENT -> stringResource(R.string.picker_state_sent)
        ItemState.EXCLUDED -> stringResource(R.string.picker_state_excluded)
        ItemState.PENDING -> stringResource(R.string.picker_state_pending)
        ItemState.OTHER -> stringResource(R.string.picker_state_other)
    }
    val description = stringResource(R.string.picker_tile_desc, media.name, stateLabel)
    val shape = RoundedCornerShape(6.dp)

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (selected) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .then(
                if (item.state == ItemState.EXCLUDED) Modifier.alpha(0.45f) else Modifier,
            )
            .clickable(enabled = canSelect, onClick = onToggle)
            .semantics { contentDescription = description },
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (media.mimeType.startsWith("video/")) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp))
                    .padding(3.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (item.state == ItemState.SENT) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = Color(0xFF2E7D32),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (item.state == ItemState.EXCLUDED) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_block),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (canSelect) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .border(2.dp, Color.White, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun SelectionPanel(
    count: Int,
    tab: PickerTab,
    onClear: () -> Unit,
    onSend: () -> Unit,
    onExclude: () -> Unit,
    onInclude: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        shadowElevation = 8.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.picker_selected_count, count),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.picker_clear_selection))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (tab == PickerTab.EXCLUDED) {
                    OutlinedButton(
                        onClick = onInclude,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    ) {
                        Text(stringResource(R.string.picker_action_include))
                    }
                } else {
                    OutlinedButton(
                        onClick = onExclude,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    ) {
                        Text(stringResource(R.string.picker_action_exclude))
                    }
                }
                Button(
                    onClick = onSend,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.picker_action_send))
                }
            }
        }
    }
}
