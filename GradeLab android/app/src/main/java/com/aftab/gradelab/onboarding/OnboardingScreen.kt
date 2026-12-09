package com.aftab.gradelab.onboarding

import android.animation.ValueAnimator
import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.launch

internal const val OnboardingPreferences = "onboarding"
internal const val OnboardingCompleted = "completed"

internal fun needsOnboarding(context: Context): Boolean {
    val preferences = context.getSharedPreferences(OnboardingPreferences, Context.MODE_PRIVATE)
    if (preferences.contains(OnboardingCompleted)) return !preferences.getBoolean(OnboardingCompleted, false)
    val install = context.packageManager.getPackageInfo(context.packageName, 0)
    val freshInstall = install.firstInstallTime == install.lastUpdateTime
    preferences.edit { putBoolean(OnboardingCompleted, !freshInstall) }
    return freshInstall
}

private data class OnboardingPage(
    @param:RawRes val video: Int,
    @param:DrawableRes val poster: Int,
    @param:StringRes val label: Int,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val aspect: Float,
    val glow: Color,
)

private val pages = listOf(
    OnboardingPage(R.raw.onboarding_before, R.drawable.onboarding_before_poster, R.string.onboarding_before,
        R.string.onboarding_before_title, R.string.onboarding_before_detail, 864f / 1080, Color(0xFF667685).copy(alpha = .22f)),
    OnboardingPage(R.raw.onboarding_after, R.drawable.onboarding_after_poster, R.string.onboarding_after,
        R.string.onboarding_after_title, R.string.onboarding_after_detail, 864f / 1080, Accent.copy(alpha = .30f)),
    OnboardingPage(R.raw.onboarding_gradelab, R.drawable.onboarding_gradelab_poster, R.string.onboarding_in_app,
        R.string.onboarding_in_app_title, R.string.onboarding_in_app_detail, 720f / 1454, Accent.copy(alpha = .20f)),
)

@UnstableApi
@Composable
internal fun OnboardingScreen(onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val index = pager.currentPage
    BackHandler(enabled = index > 0) { scope.launch { pager.animateScrollToPage(index - 1) } }
    Column(modifier.fillMaxSize().background(Background)
        .background(Brush.radialGradient(listOf(pages[index].glow, Color.Transparent))),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick = onFinish, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.onboarding_skip), color = TextSecondary)
            }
        }
        HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), key = { pages[it].video }) { position ->
            OnboardingPageContent(pages[position], active = pager.settledPage == position)
        }
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val pageLabel = stringResource(R.string.onboarding_page, index + 1, pages.size)
            Row(Modifier.semantics { contentDescription = pageLabel }, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                pages.indices.forEach { page ->
                    Box(Modifier.size(if (page == index) 22.dp else 7.dp, 7.dp)
                        .background(if (page == index) Accent else Outline, CircleShape))
                }
            }
            Button(
                onClick = {
                    if (index == pages.lastIndex) onFinish()
                    else scope.launch { pager.animateScrollToPage(index + 1) }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Background),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(stringResource(if (index == pages.lastIndex) R.string.onboarding_start else R.string.onboarding_next),
                    fontWeight = FontWeight.Bold)
            }
        }
    }
}

@UnstableApi
@Composable
private fun OnboardingPageContent(page: OnboardingPage, active: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        val largeText = LocalDensity.current.fontScale > 1.3f
        val availableHeight = maxHeight
        when {
            maxWidth >= 620.dp && maxWidth > maxHeight -> Row(
                Modifier.widthIn(max = 820.dp).fillMaxWidth().height(maxHeight),
                horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { PageCopy(page) }
                Box(Modifier.weight(1f).height(availableHeight)) { OnboardingVideo(page, active) }
            }
            maxHeight < 300.dp || largeText -> Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PageCopy(page)
                Box(Modifier.fillMaxWidth().height(210.dp)) { OnboardingVideo(page, active) }
            }
            else -> Column(Modifier.widthIn(max = 520.dp).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.heightIn(min = 110.dp)) { PageCopy(page) }
                Box(Modifier.fillMaxWidth().weight(1f)) { OnboardingVideo(page, active) }
            }
        }
    }
}

@Composable
private fun PageCopy(page: OnboardingPage) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(page.label), style = MaterialTheme.typography.labelLarge,
            letterSpacing = 1.2.sp, color = Accent)
        Text(stringResource(page.title), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(stringResource(page.description), style = MaterialTheme.typography.bodyLarge, color = TextSecondary)
    }
}

@UnstableApi
@Composable
private fun OnboardingVideo(page: OnboardingPage, active: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * page.aspect)
        val shape = RoundedCornerShape(22.dp)
        var playing by rememberSaveable(page.video) { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
        Box(Modifier.width(width).height(width / page.aspect).clip(shape)
            .background(Background).border(1.dp, Outline, shape)) {
            if (active) OnboardingPlayer(page, playing, { playing = !playing })
            else OnboardingPoster(page)
        }
    }
}

@Composable
private fun OnboardingPoster(page: OnboardingPage) {
    Image(painterResource(page.poster), contentDescription = null, Modifier.fillMaxSize(),
        contentScale = ContentScale.FillBounds)
}

@UnstableApi
@Composable
private fun OnboardingPlayer(page: OnboardingPage, playing: Boolean, toggle: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(context, page.video) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://${context.packageName}/${page.video}")))
        }
    }
    var firstFrame by remember(player) { mutableStateOf(false) }
    var failed by remember(player) { mutableStateOf(false) }
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { firstFrame = true }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        val observer = LifecycleEventObserver { _, _ ->
            resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycle.addObserver(observer)
        player.addListener(listener)
        player.prepare()
        onDispose {
            player.removeListener(listener)
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(player, playing, resumed) { player.playWhenReady = playing && resumed }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { LayoutInflater.from(it).inflate(R.layout.onboarding_preview, null) as PlayerView },
            modifier = Modifier.fillMaxSize(), update = { it.player = player }, onRelease = { it.player = null },
        )
        if (!firstFrame || failed) OnboardingPoster(page)
        if (!failed) IconButton(onClick = toggle, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
            val label = stringResource(if (playing) R.string.onboarding_pause else R.string.onboarding_play)
            Box(Modifier.size(38.dp).background(Color.Black.copy(alpha = .65f), CircleShape),
                contentAlignment = Alignment.Center) {
                if (playing) Row(Modifier.semantics { contentDescription = label },
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(2) { Box(Modifier.size(3.dp, 14.dp).background(Color.White, CircleShape)) }
                }
                else Icon(Icons.Filled.PlayArrow, label, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}
