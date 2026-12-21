package com.bananaclock.app.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bananaclock.app.core.theme.BananaTheme

val PagePadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp)
val CardShape = RoundedCornerShape(16.dp)

@Composable
fun TomatoHeaderBar(
    title: String, subtitle: String? = null, onBack: (() -> Unit)? = null,
    gradient: List<Color>? = null, actions: @Composable RowScope.() -> Unit = {},
) {
    val c = BananaTheme.colors
    CompositionLocalProvider(LocalContentColor provides c.headerContent) {
        val stops = gradient ?: if (c.hasWallpaper) {
            listOf(c.headerStart.copy(.95f), c.headerEnd.copy(.78f))
        } else listOf(c.headerStart, c.headerEnd)
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(stops))
            .statusBarsPadding().heightIn(min = 60.dp).padding(start = if (onBack == null) 20.dp else 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) TomatoIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack)
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) Text(subtitle, fontSize = 12.sp, lineHeight = 18.sp,
                    color = c.headerContent.copy(.88f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
    }
}

@Composable
fun TomatoIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon, label, Modifier.size(23.dp))
    }
}

data class TomatoTab(val label: String, val icon: ImageVector, val activeIcon: ImageVector = icon)

@Composable
fun TomatoBottomBar(items: List<TomatoTab>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val c = BananaTheme.colors
    Column(Modifier.fillMaxWidth().background(c.bottomBarBg).navigationBarsPadding()) {
        HorizontalDivider(thickness = .5.dp, color = c.cardBorder)
        Row {
            items.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                val tint by animateColorAsState(if (selected) c.accent else c.textSecondary, label = "tab color")
                val scale by animateFloatAsState(if (selected) 1.1f else 1f, label = "tab size")
                Column(Modifier.weight(1f).heightIn(min = 58.dp).selectable(selected, role = Role.Tab) { onSelect(index) }
                    .padding(vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Icon(if (selected) tab.activeIcon else tab.icon, null, Modifier.size(23.dp).scale(scale), tint)
                    Text(tab.label, color = tint, fontSize = 11.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
fun TomatoSurfaceCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = BananaTheme.colors
    Column(modifier.fillMaxWidth().clip(CardShape).background(c.cardSurface).border(1.dp, c.cardBorder, CardShape)
        .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)), content = content)
}

@Composable
fun TomatoSegmentBar(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = BananaTheme.colors
    Row(modifier.fillMaxWidth().clip(CircleShape).background(c.subtleFill).padding(4.dp)) {
        options.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            val color by animateColorAsState(if (selected) c.cardSurface else Color.Transparent, label = "segment")
            Box(Modifier.weight(1f).heightIn(min = 38.dp).clip(CircleShape).background(color)
                .selectable(selected, role = Role.Tab) { onSelect(i) }, Alignment.Center) {
                Text(label, fontSize = 13.sp, color = if (selected) c.accent else c.textSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun TomatoTagChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = BananaTheme.colors
    Box(modifier.heightIn(min = 40.dp).clip(CircleShape).selectable(selected, onClick = onClick), Alignment.Center) {
        Text(label, Modifier.background(if (selected) c.accentSoft else c.subtleFill, CircleShape)
            .padding(horizontal = 13.dp, vertical = 6.dp), color = if (selected) c.accent else c.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
fun ChipStrip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(7.dp),
        Alignment.CenterVertically, content)
}

@Composable
fun TomatoInputField(
    value: String, onValueChange: (String) -> Unit, placeholder: String, label: String? = null,
    singleLine: Boolean = true, modifier: Modifier = Modifier, password: Boolean = false,
    keyboardType: KeyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
) {
    val c = BananaTheme.colors
    val shape = RoundedCornerShape(12.dp)
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label, color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
        BasicTextField(value, onValueChange, Modifier.fillMaxWidth().heightIn(min = if (singleLine) 48.dp else 82.dp)
            .background(c.subtleFill, shape).border(1.dp, if (focused) c.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }.padding(horizontal = 14.dp, vertical = 12.dp),
            singleLine = singleLine, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType), cursorBrush = SolidColor(c.accent),
            decorationBox = { field ->
                Box { if (value.isEmpty()) Text(placeholder, color = c.textSecondary, style = MaterialTheme.typography.bodyLarge); field() }
            })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TomatoBottomSheet(
    title: String, onDismiss: () -> Unit, trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = BananaTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), containerColor = c.cardSurface.copy(alpha = 1f),
        contentColor = c.textPrimary, dragHandle = {
            Box(Modifier.padding(top = 10.dp).size(36.dp, 4.dp).background(c.textMuted.copy(.35f), CircleShape))
        }) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (trailingAction != null) trailingAction() else TomatoIcon(Icons.Rounded.Close, "关闭", onDismiss)
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 22.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun ActionButton(label: String, modifier: Modifier, enabled: Boolean, brush: Brush, ink: Color, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
        .background(brush, alpha = if (enabled) 1f else .4f).clickable(enabled, role = Role.Button, onClick = onClick)
        .padding(10.dp), Alignment.Center) {
        Text(label, color = ink, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, fontSize = 15.sp)
    }
}

@Composable
fun TomatoPrimaryButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = BananaTheme.colors
    ActionButton(label, modifier, enabled, Brush.horizontalGradient(listOf(c.headerStart, c.headerEnd)), Color.White, onClick)
}

@Composable
fun TomatoSecondaryButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = BananaTheme.colors
    ActionButton(label, modifier, enabled, SolidColor(c.subtleFill), c.textPrimary, onClick)
}

@Composable
fun TomatoDangerButton(label: String, onClick: () -> Unit) {
    val color = BananaTheme.colors.danger
    ActionButton(label, Modifier, true, SolidColor(color.copy(.11f)), color, onClick)
}

@Composable
fun TomatoSwitch(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val c = BananaTheme.colors
    val offset by animateDpAsState(if (checked) 19.dp else 3.dp, label = "thumb")
    val background by animateColorAsState(if (checked) c.accent else c.textMuted.copy(.55f), label = "track")
    Box(Modifier.size(48.dp).semantics { contentDescription = label }.toggleable(checked, role = Role.Switch, onValueChange = onChange), Alignment.Center) {
        Box(Modifier.size(44.dp, 28.dp).background(background, CircleShape), Alignment.CenterStart) {
            Box(Modifier.offset(x = offset).size(22.dp).background(Color.White, CircleShape))
        }
    }
}

@Composable
fun TomatoSettingRow(icon: ImageVector, title: String, value: String? = null, subtitle: String? = null,
                     tint: Color = BananaTheme.colors.accent, onClick: () -> Unit) {
    val c = BananaTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(34.dp).background(tint.copy(.12f), RoundedCornerShape(10.dp)), Alignment.Center) {
            Icon(icon, null, Modifier.size(19.dp), tint)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (value != null) Text(value, Modifier.widthIn(max = 120.dp), fontSize = 12.sp, color = c.textSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), c.textMuted)
    }
}

@Composable
fun TomatoEmptyState(title: String, hint: String, icon: ImageVector = Icons.Rounded.Checklist, illustrationType: String = "todo") {
    val c = BananaTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 44.dp, horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        when (illustrationType) {
            "stats" -> EmptyStatsIllustration()
            "letter" -> EmptyLetterIllustration()
            "timeline" -> EmptyTimelineIllustration()
            else -> EmptyTodoIllustration(icon)
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(hint, color = c.textSecondary, textAlign = TextAlign.Center, fontSize = 13.sp)
    }
}

@Composable
fun TomatoToastBanner(message: String, modifier: Modifier = Modifier) {
    Text(message, modifier.background(Color(0xEE252731), RoundedCornerShape(22.dp)).padding(18.dp, 11.dp),
        color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TomatoSlider(
    value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0, onValueChangeFinished: (() -> Unit)? = null,
) {
    val c = BananaTheme.colors
    val fraction = (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
    Slider(value = value, onValueChange = onValueChange, valueRange = valueRange, steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(Modifier.size(22.dp).background(c.cardSurface, CircleShape).border(4.dp, c.accent, CircleShape))
        },
        track = {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.cardBorder)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(c.accent, CircleShape))
            }
        })
}

@Composable
fun TomatoProgress(fraction: Float, color: Color = BananaTheme.colors.accent) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(color.copy(.22f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(color, CircleShape))
    }
}

@Composable
fun PulseDot(color: Color, active: Boolean = true) {
    val opacity = if (active) rememberInfiniteTransition(label = "pulse").animateFloat(.45f, 1f,
        infiniteRepeatable(tween(950), RepeatMode.Reverse), label = "dot").value else 1f
    Box(Modifier.size(8.dp).background(color.copy(alpha = opacity), CircleShape))
}
