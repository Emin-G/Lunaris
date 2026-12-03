package studio.arite.lunaris.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.SharedStorage
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisType
import java.io.File

private class Folder(val dir: File, val folders: Int, val files: Int)

/**
 * Browses the folders of shared storage; [dir] null lists the storage volumes themselves. Files that
 * [files] accepts are listed after the folders, to be picked as [picked] through [onPick].
 */
@Composable
fun FolderBrowser(
    volumes: List<SharedStorage.Volume>,
    dir: File?,
    title: String,
    onOpen: (File?) -> Unit,
    files: ((File) -> Boolean)? = null,
    picked: File? = null,
    onPick: (File) -> Unit = {},
) {
    val volume = volumes.firstOrNull { dir != null && dir.path.startsWith(it.dir.path) }
    val folders by produceState<List<Folder>?>(null, dir, volumes) {
        value = null
        value = withContext(Dispatchers.IO) {
            if (dir == null) {
                volumes.map { Folder(it.dir, 0, 0) }
            } else {
                val children = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
                children.filter { it.isDirectory }.map { child ->
                    val inside = child.listFiles().orEmpty()
                    Folder(child, inside.count { it.isDirectory }, inside.count { it.isFile })
                } + children.filter { it.isFile && files?.invoke(it) == true }.map { Folder(it, -1, -1) }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Text(title, Modifier.padding(top = 10.dp, bottom = 6.dp), style = LunarisType.title, color = Color.White)
        Breadcrumb(volumes, volume, dir, onOpen)
        val list = folders
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(36.dp) }
            list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.empty_folder), style = LunarisType.body, color = Lunaris.colors.textTertiary)
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it.dir.path }) { folder ->
                    if (folder.folders < 0) {
                        val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, folder.dir.length())
                        EntryRow(LunarisIcons.Play, folder.dir.name, size, selected = folder.dir == picked) { onPick(folder.dir) }
                        return@items
                    }
                    val label = if (dir == null) volumes.first { it.dir == folder.dir }.label else folder.dir.name
                    val meta = if (dir == null) folder.dir.path else stringResource(R.string.folder_meta, folder.folders, folder.files)
                    EntryRow(if (dir == null) LunarisIcons.Drive else LunarisIcons.Folder, label, meta, selected = false) { onOpen(folder.dir) }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumb(volumes: List<SharedStorage.Volume>, volume: SharedStorage.Volume?, dir: File?, onOpen: (File?) -> Unit) {
    val crumbs = buildList {
        if (volumes.size > 1) add(stringResource(R.string.storage_all) to null)
        if (volume != null && dir != null) {
            add(volume.label to volume.dir)
            var path = volume.dir
            dir.path.removePrefix(volume.dir.path).split('/').filter { it.isNotEmpty() }.forEach {
                path = File(path, it)
                add(it to path)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dir != null && (volume == null || dir != volume.dir)) {
            Icon(LunarisIcons.Back, null, Modifier.size(28.dp).clickable { onOpen(dir.parentFile) }.padding(4.dp), tint = Color.White)
        }
        crumbs.forEachIndexed { i, (label, target) ->
            if (i > 0) Icon(LunarisIcons.ChevronRight, null, Modifier.size(14.dp), tint = Color(0x66FFFFFF))
            val last = i == crumbs.lastIndex
            Text(
                label,
                Modifier.clickable(enabled = !last) { onOpen(target) }.padding(horizontal = 4.dp, vertical = 2.dp),
                style = LunarisType.caption.copy(fontWeight = if (last) LunarisType.bodyStrong.fontWeight else LunarisType.caption.fontWeight),
                color = if (last) Color.White else Lunaris.colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun EntryRow(icon: ImageVector, title: String, meta: String, selected: Boolean, badge: String? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(18.dp)
    val colors = Lunaris.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    selected -> colors.selection
                    hovered -> Color(0x12FFFFFF)
                    else -> Color(0x09FFFFFF)
                },
                shape,
            )
            .border(1.dp, if (selected) Color(0x73B4C3F5) else Color(0x0FFFFFFF), shape)
            .clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(Color(0x12FFFFFF), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(21.dp), tint = colors.accentSoft)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = LunarisType.body, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, style = LunarisType.caption, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) Badge(badge, color = Color(0xFFC7DCFF), background = Color(0x1F93C5FD))
        if (selected) Icon(LunarisIcons.Check, null, Modifier.size(22.dp), tint = colors.accentSoft)
    }
}
