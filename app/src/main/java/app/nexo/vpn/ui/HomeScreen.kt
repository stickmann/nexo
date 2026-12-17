package app.nexo.vpn.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.nexo.vpn.data.RenewalPolicy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nexo.vpn.data.ServerProfile
import app.nexo.vpn.data.Store
import app.nexo.vpn.data.Subscription
import app.nexo.vpn.vpn.NexoVpnService
import app.nexo.vpn.vpn.VpnStatus

@Composable
fun HomeScreen(vm: MainViewModel, onToggle: () -> Unit, openServers: () -> Unit, modifier: Modifier = Modifier) {
    val state by Store.state.collectAsStateWithLifecycle()
    val status by NexoVpnService.status.collectAsStateWithLifecycle()
    val traffic by NexoVpnService.traffic.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val selected = state.selected
    val sub = state.subscriptions.firstOrNull { it.id == selected?.subId } ?: state.subscriptions.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF16204A), Bg)))
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Text("Nexo", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        // Вернулись со страницы продления — сразу обновляем подписку
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResumeAfterRenewal() }
        sub?.let { s -> SubscriptionCard(s, onRenew = { ctx -> vm.openRenewal(ctx, s) }) }

        // Кнопка занимает свободное место, но не больше 240 dp: на невысоких экранах и при длинном
        // объявлении провайдера она уменьшается, а не выталкивает карточку сервера за нижний край.
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight, 240.dp)
            ConnectButton(status, enabled = selected != null, onClick = onToggle, size = side)
        }
        Spacer(Modifier.height(16.dp))

        val (title, color) = when (val s = status) {
            VpnStatus.Idle -> "Не подключено" to Muted
            VpnStatus.Connecting -> "Подключение…" to Amber
            is VpnStatus.Connected -> "Подключено" to Green
            is VpnStatus.Error -> "Ошибка: ${s.message}" to Red
        }
        Text(title, color = color, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        val connected = status as? VpnStatus.Connected
        Text(
            if (connected != null) formatDuration((traffic.timestamp - connected.since).coerceAtLeast(0)) else " ",
            color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp),
        )
        if (connected != null) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                SpeedLabel(Icons.Rounded.ArrowDownward, formatSpeed(traffic.rxSpeed), Green)
                SpeedLabel(Icons.Rounded.ArrowUpward, formatSpeed(traffic.txSpeed), Accent)
            }
        }

        Spacer(Modifier.height(20.dp))
        ServerCard(selected, selected?.let { pings[it.id] }, onClick = openServers)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SpeedLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 14.sp)
    }
}

@Composable
private fun ConnectButton(status: VpnStatus, enabled: Boolean, onClick: () -> Unit, size: Dp = 240.dp) {
    val target = when (status) {
        is VpnStatus.Connected -> Green
        VpnStatus.Connecting -> Amber
        else -> Accent
    }
    val color by animateColorAsState(target, tween(400), label = "btn")
    // Пропорции рассчитаны на 240 dp: кольцо 210, кнопка 180, значок 84
    val k = size / 240.dp
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
        // Бесконечная анимация только на время подключения: в покое экран не тратит батарею
        if (status is VpnStatus.Connecting) PulseRing(color, 180.dp * k)
        if (status is VpnStatus.Connected) {
            Box(Modifier.size(210.dp * k).clip(CircleShape).background(color.copy(alpha = 0.12f)))
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(180.dp * k)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Surface1)))
                .border(3.dp, color, CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
        ) {
            Icon(
                Icons.Rounded.PowerSettingsNew, contentDescription = "Подключить",
                tint = if (enabled) color else Muted, modifier = Modifier.size(84.dp * k),
            )
        }
    }
}

@Composable
private fun PulseRing(color: Color, size: Dp) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(
        initialValue = 1f, targetValue = 1.25f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "ring",
    )
    val ringAlpha by pulse.animateFloat(
        initialValue = 0.5f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "alpha",
    )
    Box(Modifier.size(size).scale(ring).clip(CircleShape).background(color.copy(alpha = ringAlpha)))
}

@Composable
private fun SubscriptionCard(sub: Subscription, onRenew: (android.content.Context) -> Unit) {
    val context = LocalContext.current
    // Мелкий текст карточки с плотным межстрочным интервалом: по умолчанию у Material он 24 sp
    ProvideTextStyle(LocalTextStyle.current.copy(lineHeight = 18.sp)) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface1).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sub.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.supportUrl.isNotBlank()) {
                IconButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sub.supportUrl))) }
                }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.SupportAgent, "Поддержка", tint = Muted)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (sub.total > 0) {
            Text("Трафик: ${formatBytes(sub.used)} из ${formatBytes(sub.total)}", color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (sub.used.toFloat() / sub.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (sub.used >= sub.total * 0.9) Red else Accent,
                trackColor = Surface2,
            )
        } else {
            Text("Трафик: ${formatBytes(sub.used)} · безлимит", color = Muted, fontSize = 13.sp)
        }
        if (sub.expire > 0) {
            val days = ((sub.expire * 1000 - System.currentTimeMillis()) / 86_400_000L)
            Spacer(Modifier.height(6.dp))
            Text(
                if (days >= 0) "Действует до ${formatDate(sub.expire)} (осталось $days дн.)" else "Подписка истекла ${formatDate(sub.expire)}",
                color = if (days < 3) Amber else Muted, fontSize = 13.sp,
            )
        }
        val announce = remember(sub.announce) { tidyAnnounce(sub.announce) }
        if (announce.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                announce,
                fontSize = 12.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                maxLines = 6, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Surface2)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        SubInfoBlock(sub, context)
        if (RenewalPolicy.safeUrl(sub.webPageUrl) != null) {
            Spacer(Modifier.height(14.dp))
            val urgent = RenewalPolicy.isUrgent(sub)
            Button(
                onClick = { onRenew(context) },
                modifier = Modifier.fillMaxWidth().height(40.dp),
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (urgent) Amber else Accent.copy(alpha = 0.16f),
                    contentColor = if (urgent) Color(0xFF1A1300) else Color(0xFF8FB0FF),
                ),
            ) {
                Icon(Icons.Rounded.Autorenew, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Продлить подписку", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }
    }
}

/**
 * Объявление провайдера (announce): убираем обрамление вида «=== текст ===», пробелы по краям
 * строк и пустые строки — на телефоне они только переносятся и сдвигают текст.
 */
internal fun tidyAnnounce(raw: String): String =
    raw.lines()
        .map { it.trim().trim('=', '-', '*', '~').trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

/**
 * Сообщения провайдера: sub-expire (скоро закончится) и sub-info-* (произвольный текст с кнопкой).
 * Ссылки открываются только https/tg, как у кнопки продления. Если основная кнопка «Продлить
 * подписку» уже есть, своей кнопки у уведомления о сроке нет — чтобы не было двух одинаковых.
 */
@Composable
private fun SubInfoBlock(sub: Subscription, context: android.content.Context) {
    val leftMs = sub.expire * 1000 - System.currentTimeMillis()
    val showExpire = sub.subExpire && sub.expire > 0 && leftMs < 3 * 86_400_000L
    val open = { link: String -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }
    if (showExpire) {
        val link = RenewalPolicy.safeUrl(sub.subExpireButtonLink)
            ?.takeIf { RenewalPolicy.safeUrl(sub.webPageUrl) == null }
        InfoBox(
            text = if (leftMs < 0) "Подписка закончилась" else "Подписка скоро закончится",
            color = Amber, bold = true,
            buttonText = link?.let { "Продлить" }, onButton = { link?.let(open) },
        )
    } else if (sub.subInfoText.isNotBlank()) {
        val color = when (sub.subInfoColor.lowercase()) {
            "red" -> Red
            "green" -> Green
            else -> Accent
        }
        val link = RenewalPolicy.safeUrl(sub.subInfoButtonLink)
        InfoBox(
            text = sub.subInfoText, color = color, bold = false,
            buttonText = sub.subInfoButtonText.takeIf { it.isNotBlank() && link != null },
            onButton = { link?.let(open) },
        )
    }
}

@Composable
private fun InfoBox(text: String, color: Color, bold: Boolean, buttonText: String?, onButton: () -> Unit) {
    Spacer(Modifier.height(10.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)).padding(12.dp),
    ) {
        Text(text, color = color, fontSize = 13.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        if (buttonText != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                buttonText, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onButton),
            )
        }
    }
}

@Composable
private fun ServerCard(server: ServerProfile?, ping: Long?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface1)
            .clickable(onClick = onClick).padding(16.dp),
    ) {
        if (server == null) {
            Text("Добавьте подписку или сервер", modifier = Modifier.weight(1f), color = Muted)
        } else {
            val (flag, name) = splitFlag(server.remark)
            FlagBadge(flag, server.protocol.title)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server.summary, color = Muted, fontSize = 12.sp)
            }
            PingBadge(ping)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Muted)
    }
}
