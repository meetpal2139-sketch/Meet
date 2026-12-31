package app.inkwell.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.inkwell.data.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun PagesButton(vm: EditorViewModel, current: Int, jump: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Text("Pages ▦") }
    if (!open) return
    Dialog({ open = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                TextButton({ open = false }) { Text("Close") }
                LazyVerticalGrid(
                    GridCells.Adaptive(130.dp), state = rememberLazyGridState(current),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(vm.pages.size, key = { vm.pages[it].id }) { i ->
                        Column(Modifier.clickable { open = false; jump(i) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Thumbnail(vm, vm.pages[i], i == current)
                            Text("${i + 1}")
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Thumbnail(vm: EditorViewModel, page: Page, selected: Boolean) {
    val image by produceState<ImageBitmap?>(null, page.image) {
        value = page.image?.let { path ->
            withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 6 })?.asImageBitmap()
            }
        }
    }
    val dark = page.image == null && Color(page.paper).luminance() < 0.2f
    Box(Modifier.fillMaxWidth().aspectRatio(1f / page.ratio)
        .border(if (selected) 3.dp else 1.dp, if (selected) Color(0xFF2563EB) else Color.Gray)
        .padding(3.dp).clipToBounds().background(Color(page.paper))) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / 1000f
            vm.inks[page.id]?.forEach { ink ->
                val p = ink.points
                if (p.isNotEmpty()) {
                    val path = Path().apply {
                        moveTo(p[0].x * s, p[0].y * s)
                        p.forEach { lineTo(it.x * s, it.y * s) }
                    }
                    val tool = ink.stroke.tool
                    val color = Color(ink.stroke.color)
                    val width = ink.stroke.width * s * when (tool) { "Highlighter" -> 5f; "Marker" -> 2f; else -> 1f }
                    drawPath(path, if (dark && color.luminance() < 0.05f) Color.White else color,
                        if (tool == "Highlighter") 0.35f else 1f, Stroke(width))
                }
            }
        }
    }
}
