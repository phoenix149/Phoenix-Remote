package fr.phoenix.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Charte Charbon feu de la maquette 0.4 validée. */
object PhoenixColors {
    val Bg = Color(0xFF0B0B0D)
    val BgDeep = Color(0xFF0C0C0F)
    val Panel = Color(0xFF17171B)
    val Panel2 = Color(0xFF1D1D21)
    val Panel3 = Color(0xFF26262C)
    val Line = Color(0xFF34343C)
    val Text = Color(0xFFF5F1EA)
    val Muted = Color(0xFFB9B3AA)
    val Faint = Color(0xFF8D877F)
    val Fire = Color(0xFFFF7A1A)
    val Fire2 = Color(0xFFFFB347)
    val Ember = Color(0xFFFF4D00)
    val Ok = Color(0xFF43D17C)
    val Warn = Color(0xFFFFC24D)
    val Bad = Color(0xFFFF6B5E)
}

@Composable
fun PhoenixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = PhoenixColors.Fire,
            background = PhoenixColors.Bg,
            surface = PhoenixColors.Panel,
            onSurface = PhoenixColors.Text,
        ),
        content = content,
    )
}

// ---------------------------------------------------------------- Icônes
// Icônes dessinées en trait fin, aucun emoji d'interface.

enum class IconKind {
    FLAME, TV, BACK, HOME, MENU, POWER, PLAY, PAUSE, REWIND, FORWARD,
    VOLUME_MINUS, VOLUME_PLUS, MUTE, CHEVRON_UP, CHEVRON_DOWN,
    CHEVRON_LEFT, CHEVRON_RIGHT, LIST, KEYBOARD, MIC, REMOTE, LINK,
}

@Composable
fun PhoenixIcon(kind: IconKind, modifier: Modifier = Modifier, tint: Color = PhoenixColors.Text) {
    Canvas(modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        fun p(x: Float, y: Float) = Offset(x / 24f * w, y / 24f * h)
        val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(vararg pts: Pair<Float, Float>) {
            val path = Path().apply {
                moveTo(p(pts[0].first, pts[0].second).x, p(pts[0].first, pts[0].second).y)
                pts.drop(1).forEach { lineTo(p(it.first, it.second).x, p(it.first, it.second).y) }
            }
            drawPath(path, tint, style = stroke)
        }
        fun fillPath(vararg pts: Pair<Float, Float>) {
            val path = Path().apply {
                moveTo(p(pts[0].first, pts[0].second).x, p(pts[0].first, pts[0].second).y)
                pts.drop(1).forEach { lineTo(p(it.first, it.second).x, p(it.first, it.second).y) }
                close()
            }
            drawPath(path, tint)
        }
        when (kind) {
            IconKind.FLAME -> {
                val path = Path().apply {
                    moveTo(p(12f, 21f).x, p(12f, 21f).y)
                    cubicTo(p(16.4f, 21f).x, p(16.4f, 21f).y, p(19f, 18.2f).x, p(19f, 18.2f).y, p(19f, 14.4f).x, p(19f, 14.4f).y)
                    cubicTo(p(19f, 11.1f).x, p(19f, 11.1f).y, p(17.5f, 9f).x, p(17.5f, 9f).y, p(15.6f, 7.4f).x, p(15.6f, 7.4f).y)
                    cubicTo(p(14.2f, 5.7f).x, p(14.2f, 5.7f).y, p(13f, 4f).x, p(13f, 4f).y, p(12.7f, 2f).x, p(12.7f, 2f).y)
                    cubicTo(p(10.2f, 3.8f).x, p(10.2f, 3.8f).y, p(8.7f, 6.2f).x, p(8.7f, 6.2f).y, p(8.5f, 8.7f).x, p(8.5f, 8.7f).y)
                    cubicTo(p(8.4f, 10.2f).x, p(8.4f, 10.2f).y, p(8.9f, 11.5f).x, p(8.9f, 11.5f).y, p(9.4f, 12.5f).x, p(9.4f, 12.5f).y)
                    cubicTo(p(8.1f, 11f).x, p(8.1f, 11f).y, p(7.3f, 9.8f).x, p(7.3f, 9.8f).y, p(7f, 8.2f).x, p(7f, 8.2f).y)
                    cubicTo(p(5.7f, 9.7f).x, p(5.7f, 9.7f).y, p(5f, 11.7f).x, p(5f, 11.7f).y, p(5f, 14.4f).x, p(5f, 14.4f).y)
                    cubicTo(p(5f, 18.2f).x, p(5f, 18.2f).y, p(7.6f, 21f).x, p(7.6f, 21f).y, p(12f, 21f).x, p(12f, 21f).y)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            IconKind.TV -> {
                line(3f to 5f, 21f to 5f, 21f to 17f, 3f to 17f, 3f to 5f)
                line(8f to 21f, 16f to 21f)
                line(12f to 17f, 12f to 21f)
            }
            IconKind.BACK -> {
                line(9f to 14f, 4f to 9f, 9f to 4f)
                line(4f to 9f, 13f to 9f)
                val path = Path().apply {
                    moveTo(p(13f, 9f).x, p(13f, 9f).y)
                    cubicTo(p(17f, 9f).x, p(17f, 9f).y, p(20f, 12f).x, p(20f, 12f).y, p(20f, 16f).x, p(20f, 16f).y)
                    cubicTo(p(20f, 20f).x, p(20f, 20f).y, p(17f, 23f).x, p(17f, 23f).y, p(13f, 23f).x, p(13f, 23f).y)
                    lineTo(p(10f, 23f).x, p(10f, 23f).y)
                }
                drawPath(path, tint, style = stroke)
            }
            IconKind.HOME -> {
                line(3f to 11f, 12f to 3f, 21f to 11f)
                line(5f to 10f, 5f to 20f, 19f to 20f, 19f to 10f)
            }
            IconKind.MENU -> {
                line(4f to 7f, 20f to 7f)
                line(4f to 12f, 20f to 12f)
                line(4f to 17f, 20f to 17f)
            }
            IconKind.POWER -> {
                line(12f to 3f, 12f to 11f)
                val path = Path().apply {
                    moveTo(p(6.3f, 6.3f).x, p(6.3f, 6.3f).y)
                    cubicTo(p(3.5f, 9f).x, p(3.5f, 9f).y, p(3.5f, 15f).x, p(3.5f, 15f).y, p(6.3f, 17.7f).x, p(6.3f, 17.7f).y)
                    cubicTo(p(9.5f, 20.5f).x, p(9.5f, 20.5f).y, p(14.5f, 20.5f).x, p(14.5f, 20.5f).y, p(17.7f, 17.7f).x, p(17.7f, 17.7f).y)
                    cubicTo(p(20.5f, 15f).x, p(20.5f, 15f).y, p(20.5f, 9f).x, p(20.5f, 9f).y, p(17.7f, 6.3f).x, p(17.7f, 6.3f).y)
                }
                drawPath(path, tint, style = stroke)
            }
            IconKind.PLAY -> fillPath(8f to 5f, 8f to 19f, 19f to 12f)
            IconKind.PAUSE -> {
                line(9f to 5f, 9f to 19f)
                line(15f to 5f, 15f to 19f)
            }
            IconKind.REWIND -> {
                fillPath(11f to 8f, 6f to 12f, 11f to 16f)
                fillPath(18f to 8f, 13f to 12f, 18f to 16f)
            }
            IconKind.FORWARD -> {
                fillPath(6f to 8f, 11f to 12f, 6f to 16f)
                fillPath(13f to 8f, 18f to 12f, 13f to 16f)
            }
            IconKind.VOLUME_MINUS -> line(5f to 12f, 19f to 12f)
            IconKind.VOLUME_PLUS -> {
                line(12f to 5f, 12f to 19f)
                line(5f to 12f, 19f to 12f)
            }
            IconKind.MUTE -> {
                fillPath(4f to 10f, 8f to 10f, 13f to 6f, 13f to 18f, 8f to 14f, 4f to 14f)
                line(17f to 9f, 22f to 15f)
                line(22f to 9f, 17f to 15f)
            }
            IconKind.CHEVRON_UP -> line(6f to 15f, 12f to 9f, 18f to 15f)
            IconKind.CHEVRON_DOWN -> line(6f to 9f, 12f to 15f, 18f to 9f)
            IconKind.CHEVRON_LEFT -> line(15f to 6f, 9f to 12f, 15f to 18f)
            IconKind.CHEVRON_RIGHT -> line(9f to 6f, 15f to 12f, 9f to 18f)
            IconKind.LIST -> {
                line(8f to 6f, 20f to 6f)
                line(8f to 12f, 20f to 12f)
                line(8f to 18f, 20f to 18f)
                drawCircle(tint, w * 0.045f, p(4.5f, 6f))
                drawCircle(tint, w * 0.045f, p(4.5f, 12f))
                drawCircle(tint, w * 0.045f, p(4.5f, 18f))
            }
            IconKind.KEYBOARD -> {
                line(3f to 6f, 21f to 6f, 21f to 18f, 3f to 18f, 3f to 6f)
                line(7f to 14f, 17f to 14f)
                drawCircle(tint, w * 0.04f, p(7f, 10f))
                drawCircle(tint, w * 0.04f, p(11f, 10f))
                drawCircle(tint, w * 0.04f, p(15f, 10f))
            }
            IconKind.MIC -> {
                line(9f to 3f, 15f to 3f, 15f to 14f, 9f to 14f, 9f to 3f)
                val path = Path().apply {
                    moveTo(p(5f, 11f).x, p(5f, 11f).y)
                    cubicTo(p(5f, 15f).x, p(5f, 15f).y, p(8f, 18f).x, p(8f, 18f).y, p(12f, 18f).x, p(12f, 18f).y)
                    cubicTo(p(16f, 18f).x, p(16f, 18f).y, p(19f, 15f).x, p(19f, 15f).y, p(19f, 11f).x, p(19f, 11f).y)
                }
                drawPath(path, tint, style = stroke)
                line(12f to 18f, 12f to 21f)
            }
            IconKind.REMOTE -> {
                line(8f to 2f, 16f to 2f, 16f to 22f, 8f to 22f, 8f to 2f)
                drawCircle(tint, w * 0.16f, p(12f, 9f), style = stroke)
                drawCircle(tint, w * 0.045f, p(12f, 17f))
            }
            IconKind.LINK -> {
                line(10f to 14f, 14f to 10f)
                val p1 = Path().apply {
                    moveTo(p(11f, 7f).x, p(11f, 7f).y)
                    lineTo(p(13f, 5f).x, p(13f, 5f).y)
                    cubicTo(p(15f, 3f).x, p(15f, 3f).y, p(18f, 3f).x, p(18f, 3f).y, p(20f, 5f).x, p(20f, 5f).y)
                    cubicTo(p(22f, 7f).x, p(22f, 7f).y, p(22f, 10f).x, p(22f, 10f).y, p(20f, 12f).x, p(20f, 12f).y)
                    lineTo(p(18f, 14f).x, p(18f, 14f).y)
                }
                drawPath(p1, tint, style = stroke)
                val p2 = Path().apply {
                    moveTo(p(13f, 17f).x, p(13f, 17f).y)
                    lineTo(p(11f, 19f).x, p(11f, 19f).y)
                    cubicTo(p(9f, 21f).x, p(9f, 21f).y, p(6f, 21f).x, p(6f, 21f).y, p(4f, 19f).x, p(4f, 19f).y)
                    cubicTo(p(2f, 17f).x, p(2f, 17f).y, p(2f, 14f).x, p(2f, 14f).y, p(4f, 12f).x, p(4f, 12f).y)
                    lineTo(p(6f, 10f).x, p(6f, 10f).y)
                }
                drawPath(p2, tint, style = stroke)
            }
        }
    }
}

// ------------------------------------------------------------- Composants

@Composable
fun AppBar(onJournal: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Logo officiel détaillé validé, sans déformation.
        Image(
            painter = painterResource(R.drawable.phoenix_remote_logo),
            contentDescription = "Logo Phoenix Remote",
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                .border(1.dp, PhoenixColors.Line, RoundedCornerShape(13.dp)),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Phoenix Remote", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
            Text(
                "Une télécommande pour les contrôler tous",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = PhoenixColors.Fire2,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                "Version 0.1.3",
                fontSize = 11.sp,
                color = PhoenixColors.Muted,
            )
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                .background(PhoenixColors.Panel2)
                .border(1.dp, PhoenixColors.Line, RoundedCornerShape(14.dp))
                .clickable { onJournal() },
            contentAlignment = Alignment.Center,
        ) {
            PhoenixIcon(IconKind.LIST)
        }
    }
}

@Composable
fun BottomNav(screen: Screen, onSelect: (Screen) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color(0xF50C0C0F))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NavItem(IconKind.REMOTE, "Télécommande", screen == Screen.REMOTE, Modifier.weight(1f)) {
            onSelect(Screen.REMOTE)
        }
        NavItem(IconKind.LINK, "Appairage", screen == Screen.PAIRING, Modifier.weight(1f)) {
            onSelect(Screen.PAIRING)
        }
        NavItem(IconKind.LIST, "Journal", screen == Screen.JOURNAL, Modifier.weight(1f)) {
            onSelect(Screen.JOURNAL)
        }
    }
}

@Composable
private fun NavItem(
    icon: IconKind,
    label: String,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(15.dp))
            .background(if (active) PhoenixColors.Fire.copy(alpha = 0.16f) else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PhoenixIcon(icon, tint = if (active) Color.White else PhoenixColors.Muted)
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color.White else PhoenixColors.Muted,
        )
    }
}

@Composable
fun ToastBar(message: String) {
    Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            message,
            color = PhoenixColors.Text,
            fontSize = 14.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xF71C1C21))
                .border(1.dp, PhoenixColors.Fire.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                .padding(horizontal = 15.dp, vertical = 13.dp),
        )
    }
}

@Composable
fun KeyButton(
    label: String,
    icon: IconKind?,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    minHeight: Dp = 52.dp,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Column(
        modifier
            .heightIn(min = minHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (primary) Brush.verticalGradient(listOf(Color(0xFFFF8A2A), Color(0xFFF35D04)))
                else Brush.verticalGradient(listOf(PhoenixColors.Panel2, PhoenixColors.Panel2)),
            )
            .border(
                1.dp,
                if (primary) Color(0xFFFF9A45) else PhoenixColors.Line,
                RoundedCornerShape(18.dp),
            )
            .clickable(enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) PhoenixIcon(icon, tint = Color.White)
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFEEE8DF),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun StatusPill(linkState: LinkState, paired: Boolean) {
    val (label, bg, fg, dot) = when {
        linkState is LinkState.Connected ->
            Quad("Appairée · Connectée", PhoenixColors.Ok.copy(alpha = 0.13f), Color(0xFF9FF0BD), PhoenixColors.Ok)
        linkState is LinkState.Reconnecting ->
            Quad("Appairée · Reconnexion…", PhoenixColors.Warn.copy(alpha = 0.14f), Color(0xFFFFD98A), PhoenixColors.Warn)
        linkState is LinkState.Connecting ->
            Quad("Appairée · Connexion…", PhoenixColors.Warn.copy(alpha = 0.14f), Color(0xFFFFD98A), PhoenixColors.Warn)
        linkState is LinkState.CertMismatch ->
            Quad("Certificat différent", PhoenixColors.Bad.copy(alpha = 0.15f), Color(0xFFFFB0A7), PhoenixColors.Bad)
        linkState is LinkState.Failed ->
            Quad("Échec, voir ci-dessous", PhoenixColors.Bad.copy(alpha = 0.15f), Color(0xFFFFB0A7), PhoenixColors.Bad)
        paired ->
            Quad("Appairée · Hors ligne", Color.White.copy(alpha = 0.07f), PhoenixColors.Muted, PhoenixColors.Muted)
        else ->
            Quad("Pas encore appairée", Color.White.copy(alpha = 0.07f), PhoenixColors.Muted, PhoenixColors.Muted)
    }
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = fg)
    }
}

private data class Quad(val a: String, val b: Color, val c: Color, val d: Color)

// --------------------------------------------------------- Écran télécommande

@Composable
fun RemoteScreen(
    profile: BoxProfile,
    linkState: LinkState,
    onKey: (RemoteKey) -> Unit,
    onPhoenixFlix: () -> Unit,
    onPairing: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Carte profil
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(PhoenixColors.Fire.copy(alpha = 0.16f), Color.White.copy(alpha = 0.03f)),
                    ),
                )
                .border(1.dp, PhoenixColors.Fire.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                .clickable { onPairing() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(17.dp))
                    .background(Color(0xFF24242A))
                    .border(1.dp, PhoenixColors.Line, RoundedCornerShape(17.dp)),
                contentAlignment = Alignment.Center,
            ) {
                PhoenixIcon(IconKind.TV, tint = PhoenixColors.Fire2)
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(profile.displayName, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
                Text(
                    (profile.serverName ?: "Android TV") + (profile.host?.let { " · $it" } ?: " · adresse à découvrir"),
                    fontSize = 13.sp,
                    color = PhoenixColors.Muted,
                )
                Spacer(Modifier.height(8.dp))
                StatusPill(linkState, profile.paired)
            }
            PhoenixIcon(IconKind.CHEVRON_RIGHT, tint = PhoenixColors.Muted)
        }

        // Bandeau d'état honnête, jamais d'écran gris bloquant
        when (linkState) {
            is LinkState.Reconnecting -> Banner(
                "Reconnexion automatique…",
                "Aucun code à retaper. Les touches restent visibles ; la première touche partira dès que la liaison revient.",
            )
            is LinkState.Failed -> Banner(linkState.message, linkState.nextAction)
            is LinkState.CertMismatch -> Banner(
                "Ce n'est pas la box appairée",
                "Le certificat présenté ne correspond pas à celui appris pendant l'appairage. " +
                    "Si tu as réinitialisé la box, oublie l'appairage dans le Journal puis réappaire.",
            )
            is LinkState.NotPaired -> Banner(
                "Pas encore appairée",
                "Va dans l'onglet Appairage : la box affichera un code, tu le taperas ici, une seule fois.",
            )
            else -> {}
        }

        // Veille en haut à droite, comme la maquette 0.4. Aucun offset
        // négatif : en 0.1.2 ils faisaient chevaucher Veille, D-pad et
        // colonne Chaîne/Clavier sur les écrans de téléphone étroits.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Spacer(Modifier.weight(3f))
            KeyButton("Veille", IconKind.POWER, Modifier.weight(1f)) { onKey(RemoteKey.POWER) }
        }
        Spacer(Modifier.height(8.dp))

        // D-pad remonté dans l'espace vide (hauteur validée 0.4), taille
        // bornée pour laisser une vraie colonne latérale sans troncature.
        Row(
            Modifier.fillMaxWidth().height(264.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                DPad(Modifier.width(248.dp), onKey)
            }
            Column(
                Modifier.width(88.dp).height(264.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                KeyButton("Chaîne +", IconKind.CHEVRON_UP, Modifier.weight(1f).fillMaxWidth()) {
                    onKey(RemoteKey.CHANNEL_UP)
                }
                KeyButton("Chaîne −", IconKind.CHEVRON_DOWN, Modifier.weight(1f).fillMaxWidth()) {
                    onKey(RemoteKey.CHANNEL_DOWN)
                }
                KeyButton("Clavier", IconKind.KEYBOARD, Modifier.weight(1f).fillMaxWidth(), enabled = false) {}
            }
        }
        Spacer(Modifier.height(10.dp))

        // Retour / Accueil / Menu juste sous le D-pad, pour le pouce
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            KeyButton("Retour", IconKind.BACK, Modifier.weight(1f)) { onKey(RemoteKey.BACK) }
            KeyButton("Accueil", IconKind.HOME, Modifier.weight(1f)) { onKey(RemoteKey.HOME) }
            KeyButton("Menu", IconKind.MENU, Modifier.weight(1f)) { onKey(RemoteKey.MENU) }
        }
        Spacer(Modifier.height(9.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            KeyButton("−10 s", IconKind.REWIND, Modifier.weight(1f)) { onKey(RemoteKey.REWIND) }
            KeyButton("Lecture/Pause", IconKind.PLAY, Modifier.weight(1.25f), primary = true) {
                onKey(RemoteKey.PLAY_PAUSE)
            }
            KeyButton("+10 s", IconKind.FORWARD, Modifier.weight(1f)) { onKey(RemoteKey.FAST_FORWARD) }
        }
        Spacer(Modifier.height(9.dp))

        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White.copy(alpha = 0.025f))
                .border(1.dp, PhoenixColors.Line, RoundedCornerShape(20.dp))
                .padding(9.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyButton("Volume −", IconKind.VOLUME_MINUS, Modifier.weight(1f)) { onKey(RemoteKey.VOLUME_DOWN) }
            Text(
                "VOLUME",
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                color = PhoenixColors.Muted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            KeyButton("Volume +", IconKind.VOLUME_PLUS, Modifier.weight(1f)) { onKey(RemoteKey.VOLUME_UP) }
        }
        Spacer(Modifier.height(9.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            KeyButton("PhoenixFlix", IconKind.FLAME, Modifier.weight(1.35f), primary = true) { onPhoenixFlix() }
            KeyButton("Muet", IconKind.MUTE, Modifier.weight(1f)) { onKey(RemoteKey.MUTE) }
            KeyButton("Voix", IconKind.MIC, Modifier.weight(1f), enabled = false) {}
        }
        Text(
            "PhoenixFlix lance PhoenixFlix TV directement sur la box appairée. " +
                "Clavier et voix arriveront dans les briques suivantes.",
            fontSize = 12.sp,
            color = PhoenixColors.Faint,
            modifier = Modifier.padding(top = 10.dp, bottom = 16.dp),
        )
    }
}

@Composable
private fun Banner(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(PhoenixColors.Warn.copy(alpha = 0.10f))
            .border(1.dp, PhoenixColors.Warn.copy(alpha = 0.55f), RoundedCornerShape(17.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Text(
            title,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFFFF0C9),
            fontSize = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            body,
            color = Color(0xFFFFE2A3),
            fontSize = 14.sp,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DPad(modifier: Modifier, onKey: (RemoteKey) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier.aspectRatio(1f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize(0.96f).clip(CircleShape)
                .background(
                    Brush.radialGradient(listOf(Color(0xFF2B2B32), Color(0xFF17171B))),
                )
                .border(1.dp, Color(0xFF3A3A43), CircleShape),
        )
        DPadButton(IconKind.CHEVRON_UP, Modifier.align(Alignment.TopCenter).padding(top = 10.dp)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress); onKey(RemoteKey.UP)
        }
        DPadButton(IconKind.CHEVRON_DOWN, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress); onKey(RemoteKey.DOWN)
        }
        DPadButton(IconKind.CHEVRON_LEFT, Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress); onKey(RemoteKey.LEFT)
        }
        DPadButton(IconKind.CHEVRON_RIGHT, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress); onKey(RemoteKey.RIGHT)
        }
        Box(
            Modifier.size(92.dp).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0xFFFF8A2A), Color(0xFFEF5703))))
                .border(1.dp, Color(0xFFFFA25C), CircleShape)
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onKey(RemoteKey.OK)
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("OK", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Color.White)
        }
    }
}

@Composable
private fun DPadButton(icon: IconKind, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(width = 72.dp, height = 62.dp).clip(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        PhoenixIcon(icon, Modifier.size(30.dp), Color(0xFFF2ECE3))
    }
}

// ---------------------------------------------------------- Écran appairage

@Composable
fun PairingScreen(
    profile: BoxProfile,
    linkState: LinkState,
    discovery: Discovery,
    onStartPairing: (String) -> Unit,
    onSubmitCode: (String, (String) -> Unit) -> Unit,
    onCancelPairing: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<DiscoveredBox>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var manualIp by remember { mutableStateOf(profile.host ?: "") }
    var code by remember { mutableStateOf("") }
    var codeError by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text("Premier appairage", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
        Text(
            "La box affiche un code de 6 caractères sur son écran, tu le tapes ici dans le téléphone. " +
                "Rien à valider sur la box. Ensuite, plus jamais de code : l'appairage reste permanent.",
            color = PhoenixColors.Muted,
            fontSize = 14.sp,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        StatusPill(linkState, profile.paired)
        Spacer(Modifier.height(16.dp))

        if (linkState is LinkState.WaitingCode || linkState is LinkState.Pairing) {
            Text(
                if (linkState is LinkState.WaitingCode) "Code affiché sur la box"
                else (linkState as LinkState.Pairing).step,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = PhoenixColors.Text,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = code,
                onValueChange = {
                    code = PairingProtocol.normalizeCode(it).take(6)
                    codeError = null
                },
                placeholder = { Text("A1B2C3", color = PhoenixColors.Faint) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    letterSpacing = 6.sp,
                    color = PhoenixColors.Text,
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PhoenixColors.Fire,
                    unfocusedBorderColor = PhoenixColors.Line,
                    focusedContainerColor = Color(0xFF0D0D10),
                    unfocusedContainerColor = Color(0xFF0D0D10),
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            codeError?.let {
                Text(it, color = Color(0xFFFFB0A7), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(14.dp))
            CtaButton("Valider le code", enabled = code.length == 6 && linkState is LinkState.WaitingCode) {
                onSubmitCode(code) { error -> codeError = error }
            }
            Spacer(Modifier.height(10.dp))
            CtaButton("Annuler l'appairage", secondary = true) { onCancelPairing() }
        } else {
            // Logo officiel détaillé en grand affichage, fidèle, sans déformation.
            Image(
                painter = painterResource(R.drawable.phoenix_remote_logo),
                contentDescription = "Logo officiel Phoenix Remote",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().height(210.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(PhoenixColors.BgDeep)
                    .border(1.dp, PhoenixColors.Line, RoundedCornerShape(24.dp)),
            )
            Spacer(Modifier.height(16.dp))
            CtaButton(if (searching) "Recherche sur le réseau…" else "Chercher la box sur le réseau", enabled = !searching) {
                if (!searching) {
                    searching = true
                    searchError = null
                    scope.launch {
                        try {
                            found = discovery.search()
                            searched = true
                        } catch (e: Exception) {
                            // La découverte ne doit jamais crasher l'application :
                            // erreur affichée, journal déjà alimenté par Discovery.
                            searched = true
                            searchError = "La recherche réseau a échoué sans fermer " +
                                "l'application (${e.javaClass.simpleName}). " +
                                "Réessaie, ou tape l'adresse IP de la box ci-dessous."
                        } finally {
                            searching = false
                        }
                    }
                }
            }
            searchError?.let {
                Text(
                    it,
                    color = Color(0xFFFFB0A7),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (searched && found.isEmpty()) {
                Text(
                    "Aucune box trouvée en mDNS. Vérifie que le téléphone et la box sont sur le même Wi-Fi " +
                        "(pas le réseau invité), ou tape l'adresse IP de la box ci-dessous. " +
                        "L'adresse se lit dans les réglages réseau de la box, ou dans l'interface de la Freebox.",
                    color = PhoenixColors.Muted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            found.forEach { box ->
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                        .background(PhoenixColors.Panel)
                        .border(1.dp, PhoenixColors.Line, RoundedCornerShape(18.dp))
                        .clickable { onStartPairing(box.host) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhoenixIcon(IconKind.TV, tint = PhoenixColors.Fire2)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(box.name, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
                        Text(box.host, color = PhoenixColors.Muted, fontSize = 13.sp)
                    }
                    Text("Appairer", color = PhoenixColors.Fire2, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(22.dp))
            Text("Ou adresse IP manuelle", fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it.trim() },
                placeholder = { Text("192.168.1.42", color = PhoenixColors.Faint) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PhoenixColors.Fire,
                    unfocusedBorderColor = PhoenixColors.Line,
                    focusedContainerColor = Color(0xFF0D0D10),
                    unfocusedContainerColor = Color(0xFF0D0D10),
                    focusedTextColor = PhoenixColors.Text,
                    unfocusedTextColor = PhoenixColors.Text,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            CtaButton("Appairer cette adresse", enabled = manualIp.isNotBlank()) {
                onStartPairing(manualIp)
            }
            if (profile.paired) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "Ce profil est déjà appairé. Réappairer n'est nécessaire que si la box a été " +
                        "réinitialisée ou si l'appairage a été oublié.",
                    color = PhoenixColors.Muted,
                    fontSize = 14.sp,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun CtaButton(label: String, secondary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(54.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(17.dp))
            .background(
                if (secondary) Brush.verticalGradient(listOf(PhoenixColors.Panel3, PhoenixColors.Panel3))
                else Brush.verticalGradient(listOf(Color(0xFFFF8A2A), Color(0xFFF35D04))),
            )
            .border(1.dp, if (secondary) PhoenixColors.Line else Color(0xFFFF9A45), RoundedCornerShape(17.dp))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontWeight = FontWeight.Black, color = Color.White, fontSize = 15.sp)
    }
}

// ------------------------------------------------------------ Écran journal

@Composable
fun JournalScreen(
    lines: List<String>,
    profile: BoxProfile,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onClearLog: () -> Unit,
    onSimulateDrop: () -> Unit,
    onForgetPairing: () -> Unit,
) {
    var confirmForget by remember { mutableStateOf(false) }
    val text = lines.joinToString("\n")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text("Journal de diagnostic", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
        Text(
            "Expurgé par construction : étapes et erreurs seulement, jamais le code, " +
                "jamais une clé, jamais un numéro de série.",
            color = PhoenixColors.Muted,
            fontSize = 14.sp,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            CtaButtonSmall("Copier", Modifier.weight(1f)) { onCopy(text) }
            CtaButtonSmall("Partager", Modifier.weight(1f)) { onShare(text) }
            CtaButtonSmall("Effacer", Modifier.weight(1f)) { onClearLog() }
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.25f))
                .border(1.dp, PhoenixColors.Line, RoundedCornerShape(18.dp))
                .padding(13.dp),
        ) {
            if (lines.isEmpty()) {
                Text("Journal vide.", color = PhoenixColors.Muted, fontSize = 13.sp)
            } else {
                lines.takeLast(80).forEach { line ->
                    Text(
                        line,
                        color = PhoenixColors.Muted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Text("Tests", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
        Spacer(Modifier.height(10.dp))
        CtaButton("Simuler une coupure, tester la reconnexion", secondary = true, enabled = profile.paired) {
            onSimulateDrop()
        }
        Spacer(Modifier.height(22.dp))
        Text("Zone sensible", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = PhoenixColors.Text)
        Spacer(Modifier.height(10.dp))
        CtaButton("Oublier l'appairage", secondary = true, enabled = profile.paired) {
            confirmForget = true
        }
        Text(
            "À ne faire que si tu veux repartir de zéro : l'identité du profil sera effacée " +
                "et il faudra retaper un code affiché par la box.",
            color = PhoenixColors.Muted,
            fontSize = 13.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
        )
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            containerColor = PhoenixColors.Panel,
            title = { Text("Oublier l'appairage ?", color = PhoenixColors.Text) },
            text = {
                Text(
                    "L'identité du profil « ${profile.displayName} » sera effacée de ce téléphone. " +
                        "Pour réappairer, la box affichera un nouveau code à taper ici.",
                    color = PhoenixColors.Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    onForgetPairing()
                }) { Text("Oui, oublier", color = PhoenixColors.Bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) {
                    Text("Annuler", color = PhoenixColors.Text)
                }
            },
        )
    }
}

@Composable
private fun CtaButtonSmall(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(14.dp))
            .background(PhoenixColors.Panel3)
            .border(1.dp, PhoenixColors.Line, RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontWeight = FontWeight.Bold, color = PhoenixColors.Text, fontSize = 14.sp)
    }
}
