package com.fiilda.launcher

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
internal fun AppDisplaySizingSettings(apps: List<LaunchableApp>, posture: Posture) {
    val saved = LocalAppDisplaySizing.current
    val save = LocalAppDisplaySizingChanger.current
    var iconScale by rememberSaveable { mutableStateOf(saved.iconScale) }
    var labelScale by rememberSaveable { mutableStateOf(saved.labelScale) }
    var sampleIndex by rememberSaveable { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val draft = AppDisplaySizing(iconScale, labelScale).normalized()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val metrics = LocalAppSizePreviewMetrics.current
    val home = metrics.home?.takeIf { it.posture == posture }
    val app = apps.getOrNull(sampleIndex.mod(apps.size.coerceAtLeast(1)))
    val preview: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CompositionLocalProvider(LocalAppDisplaySizing provides draft) {
                Box(Modifier.fillMaxWidth().background(FiiLDABlack).padding(8.dp)
                    .horizontalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    SizePreviewTile(home, app, posture)
                }
            }
            TextButton(onClick = { sampleIndex++ }, enabled = apps.size > 1) {
                Text(tr("別のアプリで確認", "Preview another app"))
            }
        }
    }
    val controls: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SizeSlider(tr("アイコン", "Icons"), iconScale, MinAppIconScale..MaxAppIconScale, !saving) { iconScale = it }
            SizeSlider(tr("アプリ名・文字", "Labels"), labelScale, MinAppLabelScale..MaxAppLabelScale, !saving) { labelScale = it }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { iconScale = 1f; labelScale = 1f }, enabled = !saving) {
                    Text(tr("標準に戻す", "Reset"))
                }
                Button(enabled = !saving && draft != saved, onClick = {
                    saving = true
                    scope.launch {
                        val success = save(draft)
                        saving = false
                        Toast.makeText(context,
                            if (success) tr("サイズを適用しました", "Sizes applied")
                            else tr("サイズを保存できませんでした", "Couldn't save sizes"),
                            Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (saving) tr("保存中", "Saving") else tr("適用", "Apply")) }
            }

        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val previewMaxHeight = maxHeight * 0.48f
        if (maxWidth >= 500.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { preview() }
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(max = previewMaxHeight)
                    .verticalScroll(rememberScrollState())) { preview() }
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
            }
        }
    }
}

@Composable
private fun SizeSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text("${(value * 100).roundToInt()}%", style = MaterialTheme.typography.bodyLarge)
        }
        Slider(value = value, onValueChange = { onChange((it * 20).roundToInt() / 20f) },
            valueRange = range, steps = 11, enabled = enabled,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = "${(value * 100).roundToInt()}%"
            })
    }
}

@Composable
private fun SizePreviewTile(cell: AppSizePreviewCell?, app: LaunchableApp?, posture: Posture) {
    if (app != null && cell != null && cell.size > 0.dp) {
        Box(Modifier.width(cell.size)) {
            AppTile(app = app, posture = posture, selected = false,
                cellSize = cell.size, interactive = false, onClick = {})
        }
    } else {
        Text(tr("準備中", "Loading"), color = FiiLDAInk)
    }
}
