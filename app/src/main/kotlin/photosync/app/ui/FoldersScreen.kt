package photosync.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.media.MediaFolder

/**
 * Экран выбора папок. [folders] == null — список ещё загружается.
 * Данные и обработчики приходят параметрами.
 */
@Composable
fun FoldersScreen(
    folders: List<MediaFolder>?,
    selected: Set<String>,
    path: List<Crumb>,
    onToggle: (path: String, on: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            ScreenHeader(
                title = stringResource(R.string.folders_title),
                path = path,
                onBack = onBack,
            )
        },
    ) { innerPadding ->
        if (folders == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val counts = folders.associate { it.path to it.count }
        val listedPaths = counts.keys
        val missingSelected = selected.filter { it !in listedPaths }
        val allPaths = folders.map { it.path } + missingSelected
        val labelled = allPaths.map { it to folderLabel(it) }
        val groups = listOf(FolderGroup.PHONE, FolderGroup.MESSENGERS).mapNotNull { group ->
            val paths = labelled.filter { it.second.group == group }.map { it.first }
            if (paths.isEmpty()) null else group to paths
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            groups.forEach { (group, paths) ->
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
                items(paths, key = { it }) { folderPath ->
                    val label = folderLabel(folderPath)
                    val count = counts[folderPath]
                    val checked = folderPath in selected
                    FolderRow(
                        name = folderName(label),
                        subtitle = if (count == null || count == 0) {
                            stringResource(R.string.folders_empty)
                        } else {
                            folderSubtitle(label, count)
                        },
                        leading = { FolderIconPlaceholder() },
                        selected = checked,
                        onClick = { onToggle(folderPath, !checked) },
                        trailing = {
                            Switch(checked = checked, onCheckedChange = null)
                        },
                    )
                }
            }
        }
    }
}
