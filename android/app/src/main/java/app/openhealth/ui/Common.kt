// The pieces every screen is built from: text styles, buttons, cards, sheets and the line chart.
package app.openhealth.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Tabular figures so numbers don't jitter as they change. */
val Numbers = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.ExtraBold)

fun shortTime(at: Instant): String = at.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
fun mediumDate(d: LocalDate): String = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

/** Read out as one item by a screen reader. */
fun Modifier.merged(): Modifier = semantics(mergeDescendants = true) {}

@Composable
fun rememberTap(): () -> Unit {
    val view = LocalView.current
    return { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
}

@Composable
fun Label(text: String) = Text(text, color = LocalPal.current.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)

@Composable
fun Hint(text: String) = Text(text, color = LocalPal.current.dim, fontSize = 15.sp)

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = LocalPal.current.dim, size: TextUnit = 13.sp,
    align: TextAlign? = null, oneLine: Boolean = false) =
    Text(text, modifier, color = color, fontSize = size, textAlign = align,
        maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = if (oneLine) TextOverflow.Ellipsis else TextOverflow.Clip)

/** A number with what it is underneath. */
@Composable
fun Stat(value: String, label: String) {
    Column {
        Text(value, style = Numbers, fontSize = 24.sp)
        Note(label, size = 12.sp)
    }
}

@Composable
fun Tile(label: String, value: String, unit: String?, sub: String?, modifier: Modifier) {
    val pal = LocalPal.current
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(12.dp).merged()) {
        Label(label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Numbers, fontSize = 22.sp, maxLines = 1)
            if (unit != null) Note(" $unit", Modifier.padding(bottom = 2.dp))
        }
        if (sub != null) Text(sub, color = pal.dim, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
fun Bar(fraction: Float, height: Dp) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(height / 2)
    Box(Modifier.fillMaxWidth().height(height).clip(shape).background(pal.line)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(shape).background(pal.accent))
    }
}

/** The rounded card everything sits in. */
@Composable
fun Panel(modifier: Modifier = Modifier, bg: Color = LocalPal.current.panel, gap: Dp = 8.dp, merge: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(bg).padding(14.dp).then(if (merge) Modifier.merged() else Modifier),
        verticalArrangement = Arrangement.spacedBy(gap), content = content)

/** A card that asks for one thing; [warn] when something is wrong rather than on offer. */
@Composable
fun PromptCard(title: String, text: String, button: String, onClick: () -> Unit, warn: Boolean = false) {
    val pal = LocalPal.current
    Panel(bg = if (warn) pal.panel2 else pal.panel) {
        Text(title, fontWeight = FontWeight.SemiBold, color = if (warn) pal.warn else Color.Unspecified)
        Note(text, size = 14.sp)
        PadButton(button, onClick, Modifier.fillMaxWidth(), primary = !warn)
    }
}

/** A sheet with a title; [details] is the short kind about one item, which doesn't scroll. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, details: Boolean = false, gap: Dp = if (details) 10.dp else 12.dp,
    content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalPal.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column((if (details) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            Text(title, fontSize = if (details) 22.sp else 20.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun PadButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    bg: Color = if (primary) LocalPal.current.accent else LocalPal.current.panel,
    fg: Color = if (primary) LocalPal.current.onAccent else LocalPal.current.text,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    fontSize: TextUnit = 16.sp,
    radius: Dp = 16.dp,
    label: String? = null,
) {
    val tap = rememberTap()
    Surface(
        onClick = { tap(); onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(radius),
        color = bg,
        contentColor = fg,
        modifier = modifier
            .defaultMinSize(minHeight = height)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(PaddingValues(horizontal = 14.dp, vertical = 10.dp))) {
            Text(text, fontSize = fontSize, fontWeight = FontWeight.SemiBold, letterSpacing = if (fontSize > 20.sp) 1.5.sp else 0.sp)
        }
    }
}

@Composable
fun IconText(glyph: String, label: String, onClick: () -> Unit) {
    val tap = rememberTap()
    Surface(onClick = { tap(); onClick() }, color = Color.Transparent, contentColor = LocalPal.current.text,
        shape = RoundedCornerShape(12.dp), modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) { Text(glyph, fontSize = 22.sp) }
    }
}

/** A row of equal-width choice buttons (units, theme). */
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) -> PadButton(label, { onPick(v) }, Modifier.weight(1f), primary = v == selected) }
    }
}

/** A compact switch (lighter than the big Choices buttons). */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    val pal = LocalPal.current
    val tap = rememberTap()
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(pal.panel).padding(3.dp)) {
        options.forEach { (v, label) ->
            val sel = v == selected
            Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (sel) pal.line else pal.panel)
                .clickable(role = Role.Tab) { tap(); onPick(v) }.semantics { contentDescription = label + if (sel) ", selected" else "" },
                contentAlignment = Alignment.Center) {
                Text(label, fontSize = 15.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) pal.text else pal.dim)
            }
        }
    }
}

/** − [text] +, moving [value] by [step] within [range]; [description] is what a screen reader says for [text]. */
@Composable
fun Stepper(text: String, value: Int, step: Int, range: IntRange, lower: String, raise: String, description: String? = null, onChange: (Int) -> Unit) {
    val spoken = if (description != null) Modifier.semantics { contentDescription = description } else Modifier
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PadButton("−", { onChange(value - step) }, Modifier.width(64.dp), enabled = value - step >= range.first, fontSize = 24.sp, label = lower)
        Text(text, style = Numbers, fontSize = 28.sp, modifier = Modifier.weight(1f).then(spoken), textAlign = TextAlign.Center)
        PadButton("+", { onChange(value + step) }, Modifier.width(64.dp), enabled = value + step <= range.last, fontSize = 24.sp, label = raise)
    }
}

@Composable
fun fieldColors() = LocalPal.current.let { pal ->
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = pal.accent, unfocusedBorderColor = pal.line, cursorColor = pal.accent,
        focusedTextColor = pal.text, unfocusedTextColor = pal.text)
}

@Composable
fun NumberField(value: String, onChange: (String) -> Unit, unit: String, modifier: Modifier, decimal: Boolean = true) {
    val pal = LocalPal.current
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = true,
        textStyle = Numbers.copy(fontSize = 22.sp, color = pal.text),
        suffix = { Text(unit, color = pal.dim) },
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        colors = fieldColors(),
        shape = RoundedCornerShape(14.dp),
    )
}

/**
 * A line through [points] (time and value, oldest first), with a dashed line at [usual]. At least
 * [minSpan] high, so tiny changes show as a flat line, not a zoomed-in zigzag.
 */
@Composable
fun LineChart(points: List<Pair<Long, Double>>, minSpan: Double, description: String, usual: Double? = null) {
    val pal = LocalPal.current
    val low = points.minOf { it.second }
    val span = (points.maxOf { it.second } - low).coerceAtLeast(minSpan)
    val start = points.first().first
    val length = (points.last().first - start).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = description }) {
        fun y(v: Double) = size.height * (1f - ((v - low) / span).toFloat()) * 0.9f + size.height * 0.05f
        if (usual != null) drawLine(pal.text.copy(alpha = 0.4f), Offset(0f, y(usual)), Offset(size.width, y(usual)), strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        val line = points.map { (x, v) -> Offset(size.width * (x - start) / length.toFloat(), y(v)) }
        line.zipWithNext { a, b -> drawLine(pal.accent, a, b, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round) }
        drawCircle(pal.accent, 3.5.dp.toPx(), line.last())
    }
}
