package com.efwiz.searsher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun M3EPlayground() {
    var dark by remember { mutableStateOf(false) }
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFFD0BCFF), onPrimary = Color(0xFF381E72),
        primaryContainer = Color(0xFF4F378B), onPrimaryContainer = Color(0xFFEADDFF),
        secondary = Color(0xFFCCC2DC), background = Color(0xFF141218),
        surface = Color(0xFF211F26), surfaceVariant = Color(0xFF49454F)
    ) else lightColorScheme(
        primary = Color(0xFF6750A4), onPrimary = Color.White,
        primaryContainer = Color(0xFFEADDFF), onPrimaryContainer = Color(0xFF21005D),
        secondary = Color(0xFF625B71), background = Color(0xFFF7F2FA),
        surface = Color(0xFFFFFBFE), surfaceVariant = Color(0xFFE7E0EC)
    )
    MaterialTheme(colorScheme = scheme) {
        var tab by remember { mutableIntStateOf(0) }
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("M3 Expressive", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("Интерактивная дизайн-песочница", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { dark = !dark }) { Icon(Icons.Default.Palette, "Сменить тему") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                listOf("Компоненты", "Движение", "Формы").forEachIndexed { i, label ->
                    FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(label) })
                }
            }
            when (tab) {
                0 -> {
                    Header("Кнопки и действия"); ButtonsDemo()
                    Header("Переключатели"); TogglesDemo()
                    Header("Ползунки"); SlidersDemo()
                    Header("Выбор и фильтры"); ChoicesDemo()
                    Header("Индикаторы"); ProgressDemo()
                    Header("Списки и карусель"); ListsDemo()
                }
                1 -> {
                    Header("Motion physics"); MotionDemo()
                    Header("Loading & progress"); ProgressDemo()
                    Header("Морфинг при взаимодействии"); ShapesDemo()
                }
                else -> {
                    Header("Shape playground"); ShapesDemo()
                    Header("Декоративные формы"); DecorativeDemo()
                }
            }
            Text("M3E Playground · Searsher", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun Header(s: String) {
    Text(s, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}
@Composable private fun DemoCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp), content = content)
    }
}
@Composable private fun ButtonsDemo() {
    var liked by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var fab by remember { mutableStateOf(false) }
    DemoCard {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { liked = !liked }, shape = RoundedCornerShape(if (liked) 18.dp else 28.dp)) {
                Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null)
                Spacer(Modifier.width(7.dp)); Text(if (liked) "Нравится" else "Нравится?")
            }
            Box {
                OutlinedButton(onClick = { menu = true }) { Text("Действие"); Icon(Icons.Default.ArrowDropDown, null) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Изменить") }, onClick = { menu = false })
                    DropdownMenuItem(text = { Text("Поделиться") }, onClick = { menu = false })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {}, modifier = Modifier.weight(1f)) { Text("Запустить") }
            OutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) { Text("Подробнее") }
        }
        AnimatedVisibility(fab) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text("Фото") })
                AssistChip(onClick = {}, label = { Text("Файл") })
                AssistChip(onClick = {}, label = { Text("Заметка") })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FloatingActionButton(onClick = { fab = !fab }) { Icon(if (fab) Icons.Default.Close else Icons.Default.Add, "Меню действий") }
        }
    }
}
@Composable private fun TogglesDemo() {
    var enabled by remember { mutableStateOf(true) }
    var checked by remember { mutableStateOf(false) }
    var tri by remember { mutableStateOf(ToggleableState.Indeterminate) }
    DemoCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Уведомления", fontWeight = FontWeight.SemiBold); Text("Пружинный switch", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Checkbox", Modifier.weight(1f)); Checkbox(checked, { checked = it })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Три состояния", Modifier.weight(1f))
            TriStateCheckbox(tri, { tri = when (tri) {
                ToggleableState.Off -> ToggleableState.On
                ToggleableState.On -> ToggleableState.Indeterminate
                ToggleableState.Indeterminate -> ToggleableState.Off
            } })
        }
    }
}
@Composable private fun SlidersDemo() {
    var value by remember { mutableFloatStateOf(.65f) }
    var centered by remember { mutableFloatStateOf(.5f) }
    var start by remember { mutableFloatStateOf(.2f) }
    var end by remember { mutableFloatStateOf(.78f) }
    var discrete by remember { mutableFloatStateOf(2f) }
    DemoCard {
        Text("Standard · " + (value * 100).toInt() + "%"); Slider(value, { value = it })
        Text("Centered · " + (centered * 200 - 100).toInt(), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(centered, { centered = it })
        Text("Range · " + (start * 100).toInt() + "–" + (end * 100).toInt() + "%")
        RangeSlider(start..end, { start = it.start; end = it.endInclusive })
        Text("Discrete · " + (discrete.toInt() + 1) + " из 5")
        Slider(discrete, { discrete = it }, valueRange = 0f..4f, steps = 3)
    }
}
@Composable private fun ChoicesDemo() {
    var radio by remember { mutableIntStateOf(0) }
    var chip by remember { mutableIntStateOf(0) }
    DemoCard {
        listOf("Материал", "Контраст", "Динамика").forEachIndexed { i, label ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(radio == i, { radio = i }); Text(label)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf("Все", "Фото", "Видео").forEachIndexed { i, label ->
                FilterChip(chip == i, { chip = i }, label = { Text(label) })
            }
        }
    }
}
@Composable private fun ProgressDemo() {
    val transition = rememberInfiniteTransition(label = "wave")
    val waveColor = MaterialTheme.colorScheme.primary
    val phase by transition.animateFloat(0f, 6.28f, infiniteRepeatable(tween(1800), RepeatMode.Restart), label = "phase")
    DemoCard {
        Text("Wavy progress")
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val path = androidx.compose.ui.graphics.Path()
            for (i in 0..120) {
                val x = size.width * i / 120f
                val y = size.height / 2 + kotlin.math.sin(i / 9f + phase) * 5f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, waveColor.copy(alpha = .2f), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, waveColor, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            CircularProgressIndicator()
            Column { Text("Загрузка данных", fontWeight = FontWeight.SemiBold); Text("Мягкая анимация", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
@Composable private fun MotionDemo() {
    var expanded by remember { mutableStateOf(false) }
    val size by animateDpAsState(if (expanded) 116.dp else 76.dp, spring(dampingRatio = .42f, stiffness = 320f), label = "shapeSize")
    DemoCard {
        Text("Нажми на фигуру — она отскочит")
        Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
            Surface(onClick = { expanded = !expanded }, modifier = Modifier.size(size), shape = RoundedCornerShape(if (expanded) 34.dp else 50.dp),
                color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Bolt, null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
        }
    }
}
@Composable private fun ShapesDemo() {
    var selected by remember { mutableIntStateOf(0) }
    val corners = listOf(18, 30, 48, 64)
    DemoCard {
        Text("Shape morphing · выбери форму")
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            corners.forEachIndexed { i, n -> FilterChip(selected == i, { selected = i }, label = { Text(n.toString() + "%") }) }
        }
        Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.size(104.dp), shape = RoundedCornerShape(percent = corners[selected]), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
        }
    }
}
@Composable private fun DecorativeDemo() {
    val colors = listOf(Color(0xFF6750A4), Color(0xFF006874), Color(0xFF9A4778), Color(0xFF8A5100), Color(0xFF386A20), Color(0xFF005AC1))
    DemoCard {
        Text("Декоративные геометрические формы")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            colors.forEachIndexed { i, color ->
                val shape = when (i) {
                    0 -> CircleShape
                    1 -> RoundedCornerShape(8.dp, 28.dp, 8.dp, 28.dp)
                    2 -> RoundedCornerShape(50.dp, 16.dp, 50.dp, 16.dp)
                    3 -> RoundedCornerShape(8.dp, 50.dp, 50.dp, 50.dp)
                    4 -> RoundedCornerShape(50.dp, 8.dp, 50.dp, 8.dp)
                    else -> RoundedCornerShape(28.dp)
                }
                Box(Modifier.size(42.dp).clip(shape).background(color))
            }
        }
        Text("Акценты для аватаров, бейджей и карточек.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun ListsDemo() {
    var selected by remember { mutableIntStateOf(0) }
    DemoCard {
        Text("Segmented list")
        listOf("Главная", "Избранное", "Архив").forEachIndexed { i, label ->
            Surface(onClick = { selected = i }, shape = RoundedCornerShape(18.dp),
                color = if (selected == i) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontWeight = if (selected == i) FontWeight.Bold else FontWeight.Normal)
                    if (selected == i) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        Text("Carousel")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("Expressive", "Dynamic", "Motion", "Shapes").forEachIndexed { i, label ->
                Card(Modifier.width(150.dp).height(112.dp), shape = RoundedCornerShape(if (i == selected) 32.dp else 22.dp),
                    colors = CardDefaults.cardColors(containerColor = listOf(Color(0xFFEADDFF), Color(0xFFD0E8FF), Color(0xFFFFDDB8), Color(0xFFC5EAC0))[i])) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text("0" + (i + 1), color = Color(0xFF332D41), fontWeight = FontWeight.Bold)
                        Text(label, color = Color(0xFF332D41), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
