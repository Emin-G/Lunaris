package studio.arite.lunaris.ui.add

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.arite.lunaris.R
import studio.arite.lunaris.programs.ExeIcon
import studio.arite.lunaris.programs.ExeScanner
import studio.arite.lunaris.programs.Palette
import studio.arite.lunaris.programs.Program
import studio.arite.lunaris.programs.SharedStorage
import studio.arite.lunaris.ui.home.ProgramIcon
import studio.arite.lunaris.ui.kit.Badge
import studio.arite.lunaris.ui.kit.ButtonStyle
import studio.arite.lunaris.ui.kit.Card
import studio.arite.lunaris.ui.kit.CardRow
import studio.arite.lunaris.ui.kit.EntryRow
import studio.arite.lunaris.ui.kit.FolderBrowser
import studio.arite.lunaris.ui.kit.LunarisIcons
import studio.arite.lunaris.ui.kit.ConfirmDialog
import studio.arite.lunaris.ui.kit.LunarisModal
import studio.arite.lunaris.ui.kit.ModalNav
import studio.arite.lunaris.ui.kit.ModalNavTitle
import studio.arite.lunaris.ui.kit.ModalPane
import studio.arite.lunaris.ui.kit.NavItem
import studio.arite.lunaris.ui.kit.PillButton
import studio.arite.lunaris.ui.kit.SectionLabel
import studio.arite.lunaris.ui.kit.Spinner
import studio.arite.lunaris.ui.kit.TextInput
import studio.arite.lunaris.ui.theme.Lunaris
import studio.arite.lunaris.ui.theme.LunarisType
import java.io.File
import java.util.UUID

private enum class Step { Pick, Scan, Found, Empty }

/** What an installer left in the Wine prefix of program [id], to add as a program of its own. */
class Installed(val id: String, val found: List<ExeScanner.Found>)

/**
 * Adds a program: from a folder in shared storage (pick the folder, then confirm what was found), or
 * by running its installer ([onInstall]) and confirming what it [installed].
 */
@Composable
fun BoxScope.AddProgram(
    visible: Boolean,
    resumes: Int,
    installed: Installed?,
    onDismiss: () -> Unit,
    onAdd: (Program) -> Unit,
    onInstall: (File) -> Unit,
    onGrant: () -> Unit,
) {
    val context = LocalContext.current
    val internalLabel = stringResource(R.string.storage_internal)
    val granted = remember(visible, resumes) { SharedStorage.granted(context) }
    val volumes = remember(granted) { if (granted) SharedStorage.volumes(context, internalLabel) else emptyList() }
    var step by remember { mutableStateOf(Step.Pick) }
    var dir by remember { mutableStateOf<File?>(null) }
    var found by remember { mutableStateOf<List<ExeScanner.Found>>(emptyList()) }
    var chosen by remember { mutableStateOf<ExeScanner.Found?>(null) }
    var name by remember { mutableStateOf("") }
    var fromInstaller by remember { mutableStateOf(false) }
    var installer by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()

    fun choose(f: ExeScanner.Found) {
        chosen = f
        name = f.recipe?.title ?: installed?.let { ExeScanner.installedName(f.file) } ?: f.file.nameWithoutExtension
    }

    LaunchedEffect(visible, volumes, installed) {
        if (!visible) return@LaunchedEffect
        if (installed != null) {
            fromInstaller = true
            found = installed.found
            installed.found.firstOrNull()?.let(::choose)
            step = if (installed.found.isEmpty()) Step.Empty else Step.Found
        } else {
            step = Step.Pick
            if (dir == null && volumes.size == 1) dir = volumes[0].dir
        }
    }

    fun scan(folder: File) {
        step = Step.Scan
        scope.launch {
            val start = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) { ExeScanner.scan(context, folder) }
            delay((900 - (System.currentTimeMillis() - start)).coerceAtLeast(0))
            found = result
            if (result.isEmpty()) {
                step = Step.Empty
            } else {
                choose(result[0])
                step = Step.Found
            }
        }
    }

    // Closing right after an install throws the installed program away, so it asks first.
    var discarding by remember { mutableStateOf(false) }
    val close = if (installed?.found?.isNotEmpty() == true) { { discarding = true } } else onDismiss
    LunarisModal(visible, close, outsideCloses = installed == null) {
        ModalNav(title = { ModalNavTitle(stringResource(R.string.add_title)) }) {
            NavItem(LunarisIcons.Folder, stringResource(R.string.add_from_folder), selected = !fromInstaller, onClick = {
                fromInstaller = false
                step = Step.Pick
            })
            NavItem(LunarisIcons.Recipe, stringResource(R.string.add_from_recipe), selected = false, onClick = {}, enabled = false, badge = stringResource(R.string.soon))
            NavItem(LunarisIcons.Download, stringResource(R.string.add_run_installer), selected = fromInstaller, onClick = {
                fromInstaller = true
                step = Step.Pick
            })
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (!granted) {
                ModalPane(header = {}, onClose = close) { PermissionPage(onGrant) }
            } else ModalPane(
                header = { Stepper(confirming = step == Step.Found) },
                onClose = close,
                footer = {
                    when (step) {
                        Step.Pick -> {
                            PillButton(stringResource(R.string.cancel), close)
                            if (fromInstaller) {
                                PillButton(stringResource(R.string.add_install_start), { installer?.let(onInstall) }, style = ButtonStyle.Primary, enabled = installer != null)
                            } else {
                                PillButton(stringResource(R.string.add_use_folder), { dir?.let(::scan) }, style = ButtonStyle.Primary, enabled = dir != null)
                            }
                        }
                        Step.Scan -> PillButton(stringResource(R.string.cancel), { step = Step.Pick })
                        Step.Found -> {
                            PillButton(stringResource(R.string.back), { step = Step.Pick })
                            PillButton(stringResource(R.string.add_to_home), {
                                val f = chosen ?: return@PillButton
                                // An installed program keeps the prefix it was installed into.
                                if (installed != null) onAdd(draft(f, name, installed.id))
                                else onAdd(draft(f, name, UUID.randomUUID().toString().take(8)).copy(folder = dir?.path))
                            }, style = ButtonStyle.Primary, enabled = name.isNotBlank())
                        }
                        Step.Empty -> PillButton(stringResource(R.string.add_other_folder), { step = Step.Pick })
                    }
                },
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = { (fadeIn(tween(300)) + slideInHorizontally(tween(380)) { it / 24 }) togetherWith fadeOut(tween(150)) },
                    label = "step",
                ) { s ->
                    when (s) {
                        Step.Pick -> if (fromInstaller) {
                            FolderBrowser(
                                volumes, dir, stringResource(R.string.add_installer_pick_title), onOpen = { dir = it },
                                files = { it.extension.lowercase() in setOf("exe", "msi") }, picked = installer, onPick = { installer = it },
                            )
                        } else {
                            FolderBrowser(volumes, dir, stringResource(R.string.add_pick_title), onOpen = { dir = it })
                        }
                        Step.Scan -> CenterPage {
                            Spinner()
                            Text(stringResource(R.string.add_scanning), style = LunarisType.heading.copy(fontSize = LunarisType.body.fontSize * 1.2f), color = Color.White)
                            Text(dir?.name.orEmpty(), style = LunarisType.body, color = Lunaris.colors.textTertiary)
                        }
                        Step.Found -> chosen?.let { FoundPage(found, it, name, onName = { name = it }, onChoose = ::choose) }
                        Step.Empty -> CenterPage {
                            Box(Modifier.size(64.dp).background(Color(0x12FFFFFF), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                                Icon(LunarisIcons.Search, null, Modifier.size(30.dp), tint = Lunaris.colors.accentSoft)
                            }
                            val emptyTitle = if (installed != null) R.string.add_installed_empty_title else R.string.add_empty_title
                            val emptyBody = if (installed != null) stringResource(R.string.add_installed_empty_body) else stringResource(R.string.add_empty_body, dir?.name.orEmpty())
                            Text(stringResource(emptyTitle), style = LunarisType.heading, color = Color.White)
                            Text(emptyBody, style = LunarisType.body, color = Lunaris.colors.textTertiary, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }

    if (discarding && visible) {
        ConfirmDialog(
            title = name.ifBlank { stringResource(R.string.add_title) },
            question = stringResource(R.string.add_discard_question),
            body = stringResource(R.string.add_discard_body),
            confirm = stringResource(R.string.add_discard),
            onCancel = { discarding = false },
            onConfirm = {
                discarding = false
                onDismiss()
            },
        ) { Icon(LunarisIcons.Download, null, Modifier.size(44.dp), tint = Lunaris.colors.accentSoft) }
    }
}

private fun draft(found: ExeScanner.Found, name: String, id: String) = Program(
    id = id,
    name = name.trim(),
    exe = found.file.path,
    recipe = found.recipe?.id,
    palette = found.recipe?.palette ?: Palette.forName(name.trim().ifEmpty { found.file.name }),
)

@Composable
private fun Stepper(confirming: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        StepDot(1, stringResource(R.string.add_step_folder), on = true)
        Box(Modifier.width(28.dp).height(1.dp).background(Color(0x2EFFFFFF)))
        StepDot(2, stringResource(R.string.add_step_confirm), on = confirming)
    }
}

@Composable
private fun StepDot(number: Int, label: String, on: Boolean) {
    val colors = Lunaris.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(22.dp).background(if (on) colors.primary else Color(0x1AFFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$number", style = LunarisType.caption.copy(fontWeight = LunarisType.bodyStrong.fontWeight), color = if (on) colors.onPrimary else Color.White)
        }
        Text(label, style = LunarisType.caption.copy(fontWeight = LunarisType.body.fontWeight), color = if (on) Color.White else Color(0x80FFFFFF))
    }
}

@Composable
private fun CenterPage(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) { content() }
}

@Composable
private fun PermissionPage(onGrant: () -> Unit) {
    CenterPage {
        Box(Modifier.size(72.dp).background(Color(0x29A0B2F0), RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
            Icon(LunarisIcons.Folder, null, Modifier.size(34.dp), tint = Lunaris.colors.accentSoft)
        }
        Text(stringResource(R.string.storage_title), style = LunarisType.heading, color = Color.White)
        Text(
            stringResource(R.string.storage_body),
            Modifier.width(440.dp),
            style = LunarisType.body,
            color = Lunaris.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        PillButton(stringResource(R.string.storage_grant), onGrant, style = ButtonStyle.Primary)
    }
}

@Composable
private fun FoundPage(
    found: List<ExeScanner.Found>,
    chosen: ExeScanner.Found,
    name: String,
    onName: (String) -> Unit,
    onChoose: (ExeScanner.Found) -> Unit,
) {
    val root = found.minOf { it.file.path.length - it.file.name.length }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.add_found_title), Modifier.padding(top = 10.dp, bottom = 22.dp), style = LunarisType.title, color = Color.White)
        val icon by produceState<ImageBitmap?>(null, chosen.file) { value = withContext(Dispatchers.IO) { ExeIcon.read(chosen.file)?.asImageBitmap() } }
    Row(horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            ProgramIcon(draft(chosen, name.ifBlank { chosen.file.nameWithoutExtension }, "draft"), 128.dp, preview = icon)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.add_name), Modifier.padding(bottom = 8.dp), style = LunarisType.caption.copy(fontWeight = LunarisType.body.fontWeight), color = Color(0xB3FFFFFF))
                TextInput(name, onName)
                if (found.size > 1) {
                    SectionLabel(pluralStringResource(R.plurals.add_exes, found.size, found.size))
                    LazyColumn(Modifier.heightIn(max = 236.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(found, key = { it.file.path }) { f ->
                            val relative = f.file.path.drop(root.coerceAtMost(f.file.path.length))
                            EntryRow(
                                LunarisIcons.Play, f.file.name, relative, selected = f.file == chosen.file,
                                badge = f.recipe?.let { stringResource(R.string.recipe_applied, it.short) },
                            ) { onChoose(f) }
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Card {
                    CardRow(stringResource(R.string.add_exe), chosen.file.path)
                    CardRow(
                        stringResource(R.string.add_recipe),
                        chosen.recipe?.let { stringResource(R.string.add_recipe_found, it.short) } ?: stringResource(R.string.add_recipe_none),
                        divider = true,
                        trailing = chosen.recipe?.let { { Badge(stringResource(R.string.add_auto), color = Color(0xFFC7DCFF), background = Color(0x1F93C5FD)) } },
                    )
                    CardRow(stringResource(R.string.add_wine), stringResource(R.string.add_wine_new), divider = true)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
