package photosync.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import photosync.app.R
import photosync.app.media.MediaFolder

/**
 * Экран выбора папок. [folders] == null — список ещё загружается.
 * Данные и обработчики приходят параметрами.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(
    folders: List<MediaFolder>?,
    selected: Set<String>,
    onToggle: (path: String, on: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.folders_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(stringResource(R.string.folders_back))
                    }
                },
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

        val listedPaths = folders.map { it.path }.toSet()
        val missingSelected = selected.filter { it !in listedPaths }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            items(folders, key = { it.path }) { folder ->
                FolderRow(
                    path = folder.path,
                    count = folder.count,
                    checked = folder.path in selected,
                    onToggle = onToggle,
                )
            }
            items(missingSelected, key = { it }) { path ->
                FolderRow(
                    path = path,
                    count = null,
                    checked = true,
                    onToggle = onToggle,
                )
            }
        }
    }
}

/** Строка целиком нажимается через toggleable с Role.Checkbox, Checkbox без своего обработчика. */
@Composable
private fun FolderRow(
    path: String,
    count: Int?,
    checked: Boolean,
    onToggle: (path: String, on: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = { onToggle(path, it) },
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column {
            Text(text = path.removeSuffix("/"), style = MaterialTheme.typography.bodyLarge)
            if (count != null) {
                Text(
                    text = pluralStringResource(R.plurals.folders_count, count, count),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    text = stringResource(R.string.folders_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
