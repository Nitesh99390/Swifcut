package com.swiftcut.editor.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.ui.theme.*
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/*
 * Shared building blocks for the "Long Play" look: buttons, segmented controls, sheets,
 * cards and the record-groove progress ring used on the export screens.
 */

private val ButtonShape = RoundedCornerShape(18.dp)

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 56.dp),
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Marigold,
            contentColor = Ink,
            disabledContainerColor = Indigo,
            disabledContentColor = Dim
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 56.dp),
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Indigo,
            contentColor = Paper,
            disabledContainerColor = Indigo.copy(alpha = 0.5f),
            disabledContentColor = Dim
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Mist) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        shape = ButtonShape,
        colors = ButtonDefaults.textButtonColors(contentColor = color)
    ) {
        Text(text, style = SwiftType.Button.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
fun DangerOutlineButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        shape = ButtonShape,
        border = BorderStroke(1.5.dp, Ember),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ember)
    ) {
        Text(text, style = SwiftType.Button.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

/** Small rounded "Add audio" style action that sits next to a sheet title. */
@Composable
fun PillButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = Indigo, contentColor = Marigold),
        contentPadding = PaddingValues(start = if (icon != null) 10.dp else 14.dp, end = 14.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = SwiftType.Label.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), maxLines = 1)
    }
}

@Composable
private fun RowScope.ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(text, style = SwiftType.Button, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Two to four mutually exclusive choices, such as MP4 / MKV. */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Night)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (selected) Marigold else Color.Transparent)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = SwiftType.Label.copy(
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (selected) Ink else Mist,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = SwiftType.Label, color = Mist, modifier = modifier)
}

/** Sheet heading in the wide display face, with an optional action on the right. */
@Composable
fun SheetTitle(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = title,
            style = SwiftType.Headline,
            color = Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

/** Bottom sheet in Dusk with a slim handle; content gets the standard 24 dp side padding. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LongPlaySheet(
    onDismissRequest: () -> Unit,
    skipPartiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
        containerColor = Dusk,
        contentColor = Paper,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        scrimColor = Scrim.copy(alpha = 0.72f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Groove)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

/** A Dusk card with a hairline border, for grouped rows and facts. */
@Composable
fun CardSurface(
    modifier: Modifier = Modifier,
    color: Color = Dusk,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(color)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp)),
        content = content
    )
}

@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Marigold, size: Dp = 42.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(Indigo),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** Position number for rows that really are a sequence (batch order, chapter order). */
@Composable
fun NumberBadge(number: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Indigo),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = number.toString(),
            style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = Mist
        )
    }
}

/** Label over value pairs in one bordered card, e.g. "Time spent 0:48 | Speed 212x". */
@Composable
fun FactsCard(facts: List<Pair<String, String>>, modifier: Modifier = Modifier, color: Color = Dusk) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(color)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        facts.forEach { (label, value) ->
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = SwiftType.Label, color = Dim)
                Text(value, style = SwiftType.Number, color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The signature "long play" ring: a record with fine grooves and a marigold arc that fills as an
 * export runs. When [done] the whole ring and the label turn marigold.
 */
@Composable
fun GrooveRing(
    progress: Float,
    done: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {}
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val stroke = 12.dp.toPx()
            val outer = size.minDimension / 2f - stroke / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val arcTopLeft = Offset(center.x - outer, center.y - outer)
            val arcSize = Size(outer * 2f, outer * 2f)
            val clamped = progress.coerceIn(0f, 1f)

            if (done) {
                drawCircle(Marigold, radius = outer, center = center, style = Stroke(width = stroke))
            } else {
                drawCircle(Indigo, radius = outer, center = center, style = Stroke(width = stroke))
                if (clamped > 0f) {
                    drawArc(
                        color = Marigold,
                        startAngle = -90f,
                        sweepAngle = 360f * clamped,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }

            val grooveStroke = Stroke(width = 1.2.dp.toPx())
            for (i in 0 until 5) {
                drawCircle(Indigo, radius = outer * (0.87f - i * 0.043f), center = center, style = grooveStroke)
            }
            drawCircle(if (done) Marigold else Dusk, radius = outer * 0.64f, center = center)

            if (!done && clamped > 0f && clamped < 1f) {
                val angle = Math.toRadians((-90.0 + 360.0 * clamped))
                val tip = Offset(center.x + outer * cos(angle).toFloat(), center.y + outer * sin(angle).toFloat())
                drawCircle(Ink, radius = 3.5.dp.toPx(), center = tip)
            }
        }
        content()
    }
}

@Composable
fun longPlayFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Paper,
    unfocusedTextColor = Paper,
    focusedContainerColor = Night,
    unfocusedContainerColor = Night,
    cursorColor = Marigold,
    focusedBorderColor = Marigold,
    unfocusedBorderColor = Hairline,
    focusedLabelColor = Marigold,
    unfocusedLabelColor = Mist,
    focusedPlaceholderColor = Dim,
    unfocusedPlaceholderColor = Dim,
    focusedSuffixColor = Mist,
    unfocusedSuffixColor = Mist
)

val FieldShape = RoundedCornerShape(14.dp)

@Composable
fun longPlaySliderColors() = SliderDefaults.colors(
    thumbColor = Marigold,
    activeTrackColor = Marigold,
    inactiveTrackColor = Indigo,
    activeTickColor = Ink,
    inactiveTickColor = Groove
)

/** A choice that can be on or off, like a layer or a filter preset. */
@Composable
fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (selected) Marigold else Indigo)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = SwiftType.Label.copy(fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) Ink else Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp)
        )
    }
}

/** Title and description on the left, a switch on the right. */
@Composable
fun ToggleRow(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = SwiftType.BodyStrong, color = Paper)
            Text(description, style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink,
                checkedTrackColor = Marigold,
                checkedBorderColor = Marigold,
                uncheckedThumbColor = Mist,
                uncheckedTrackColor = Indigo,
                uncheckedBorderColor = Groove
            )
        )
    }
}

/** A label on the left and its current value on the right, above a slider. */
@Composable
fun ValueLabel(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = SwiftType.Label, color = Mist, modifier = Modifier.weight(1f))
        Text(value, style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = Paper)
    }
}

/** Faint concentric circles, used as the record motif on the New project card. */
@Composable
fun GrooveMotif(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.minDimension / 2f
        val ring = Stroke(width = 1.5.dp.toPx())
        var r = maxR - 2.dp.toPx()
        while (r > maxR * 0.36f) {
            drawCircle(color, radius = r, center = center, style = ring)
            r -= 12.dp.toPx()
        }
        drawCircle(color, radius = maxR * 0.19f, center = center)
    }
}

/** "9:58:42" for an hour or more, "42:18" below that. */
fun formatClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

/** "52 s", "3 min 10 s" or "1 h 04 min" for how long an export took. */
fun formatTook(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    return when {
        total < 60 -> "$total s"
        total < 3600 -> "${total / 60} min ${total % 60} s"
        else -> String.format(Locale.US, "%d h %02d min", total / 3600, (total % 3600) / 60)
    }
}
