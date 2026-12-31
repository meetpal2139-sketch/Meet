package app.inkwell.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel

private val tools = listOf("Ballpoint", "Fountain", "Brush", "Pencil", "Marker", "Highlighter", "Eraser")
private val templates = listOf("Blank", "Ruled", "Grid", "Dotted", "Cornell", "Music", "Planner", "Engineering")
private val papers = mapOf("White" to 0xFFFFFFFF, "Cream" to 0xFFFBF3DC, "Green" to 0xFFE3F1E4, "Dark" to 0xFF1F2430, "Black" to 0xFF000000)
private val colors = listOf(0xFF000000, 0xFF1D4ED8, 0xFFB91C1C, 0xFF15803D, 0xFFFACC15)

@Composable private fun Menu(label: String, options: List<String>, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("$label ▾") }
        DropdownMenu(open, { open = false }) {
            options.forEach { DropdownMenuItem({ Text(it) }, { open = false; pick(it) }) }
        }
    }
}

@Composable private fun Spectrum(start: Long, done: (Long) -> Unit) {
    var hue by remember { mutableFloatStateOf(0f) }
    var sat by remember { mutableFloatStateOf(1f) }
    var value by remember { mutableFloatStateOf(1f) }
    var chosen by remember { mutableStateOf(Color(start)) }
    fun set() { chosen = Color.hsv(hue, sat, value) }
    fun at(o: Offset, w: Int, h: Int) { hue = (o.x / w).coerceIn(0f, 1f) * 360; sat = (o.y / h).coerceIn(0f, 1f); set() }
    AlertDialog({ done(start) },
        confirmButton = { TextButton({ done(chosen.toArgb().toLong() and 0xFFFFFFFF) }) { Text("Use colour") } },
        title = { Text("Choose colour") },
        text = {
            Column {
                Canvas(Modifier.fillMaxWidth().height(200.dp)
                    .pointerInput(Unit) { detectTapGestures { at(it, size.width, size.height) } }
                    .pointerInput(Unit) { detectDragGestures { c, _ -> at(c.position, size.width, size.height) } }) {
                    drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f, 1f, 1f) }))
                    drawRect(Brush.verticalGradient(listOf(Color.White, Color.Transparent)))
                }
                Text("Brightness")
                Slider(value, { value = it; set() })
                Box(Modifier.fillMaxWidth().height(32.dp).background(chosen))
            }
        })
}

@Composable fun EditorScreen(vm: EditorViewModel = hiltViewModel()) {
    var tool by remember { mutableStateOf("Ballpoint") }
    val prefs = LocalContext.current.getSharedPreferences("pens", 0)
    var palette by remember { mutableStateOf(prefs.getString("palette", null)?.split(",")?.map { it.toLong() } ?: colors) }
    var slot by remember { mutableIntStateOf(prefs.getInt("slot", 0).coerceIn(0, colors.lastIndex)) }
    val color = palette[slot]
    fun use(c: Long) {
        palette = palette.toMutableList().also { it[slot] = c }
        prefs.edit().putString("palette", palette.joinToString(",")).apply()
    }
    var size by remember { mutableFloatStateOf(5f) }
    var finger by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var view by remember { mutableStateOf<InkView?>(null) }
    var previous by remember { mutableStateOf("Ballpoint") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.import(uri, page) } }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Menu(tool, tools) { previous = tool; tool = it }
            palette.forEachIndexed { i, c ->
                Box(Modifier.size(if (slot == i) 36.dp else 26.dp).background(Color(c), MaterialTheme.shapes.extraLarge).clickable {
                    if (slot == i) picking = true else { slot = i; prefs.edit().putInt("slot", i).apply() }
                })
            }
            Box(Modifier.size(34.dp).background(Color(color)).clickable { picking = true })
            TextButton({ picking = true }) { Text("Spectrum") }
            FilterChip(tool == "Picker", { if (tool != "Picker") { previous = tool; tool = "Picker" } }, { Text("Pick from page") })
            Slider(size, { size = it }, Modifier.width(140.dp), valueRange = 2f..16f)
            TextButton(vm::undo) { Text("Undo") }
            TextButton(vm::redo) { Text("Redo") }
            FilterChip(finger, { finger = !finger }, { Text("Finger draws") })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text("Page ${page + 1} of ${vm.pages.size}", Modifier.padding(horizontal = 8.dp))
            PagesButton(vm, page) { view?.goTo(it) }; Menu("Add page", templates) { vm.addPage(page, it); view?.let { v -> v.post { v.goTo(page + 1) } } }
            TextButton({ vm.deletePage(page) }, enabled = vm.pages.size > 1) { Text("Delete page") }
            Menu("Paper colour", papers.keys.toList()) { vm.paper(papers.getValue(it)) }
            TextButton({ importer.launch(arrayOf("application/pdf", "image/*")) }) { Text("Import PDF or photo") }
            TextButton({ view?.zoomBy(0.8f) }) { Text("Zoom −") }
            TextButton({ view?.zoomBy(0f) }) { Text("Fit") }
            TextButton({ view?.zoomBy(1.25f) }) { Text("Zoom +") }
        }
        AndroidView(
            factory = { InkView(it).also { v -> v.vm = vm; view = v } },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            update = { v ->
                v.tool = tool; v.color = color; v.size = size; v.finger = finger
                v.onPage = { page = it }
                v.onSwitch = { val t = tool; tool = previous; previous = t }
                v.onPick = { use(it.toLong() and 0xFFFFFFFF); tool = previous }
                vm.version
                v.invalidate()
            })
    }
    if (picking) Spectrum(color) { use(it); picking = false }
}
