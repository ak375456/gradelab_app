package com.aftab.gradelab.purchases

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.stringResource
import com.aftab.gradelab.R
import com.aftab.gradelab.editor.WorkspaceGlyph
import com.aftab.gradelab.editor.WorkspaceGlyphKind
import java.math.BigDecimal

private val ProAccent = Color(0xFF73E6FA)
internal val ProGold = Color(0xFFFFCE78)
private val ProBackground = Color(0xFF090B0F)
private val Secondary = Color.White.copy(alpha = .65f)
private const val Site = "https://ak375456.github.io/gradelab/"

@Composable
internal fun Paywall(activity: Activity, store: ProBilling, dismiss: () -> Unit) {
    var selection by rememberSaveable { mutableStateOf(ProPlan.Lifetime) }
    val uri = LocalUriHandler.current
    val price = store.prices[selection]
    val busy = store.purchasing
    val cameraDetail = stringResource(R.string.camera_access_detail)
    val cameraRecording = store.requestedFeature == cameraDetail
    val manage = "https://play.google.com/store/account/subscriptions?sku=${ProBilling.SubscriptionId}&package=${activity.packageName}"
    LaunchedEffect(Unit) { store.refresh() }
    Dialog(onDismissRequest = { if (!busy) dismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnBackPress = !busy, dismissOnClickOutside = false,
    )) {
        MaterialTheme(colorScheme = darkColorScheme(primary = ProAccent, background = ProBackground, surface = ProBackground)) {
            BoxWithConstraints(Modifier.fillMaxSize().background(ProBackground).safeDrawingPadding()) {
                val heroHeight = (maxHeight * .42f).coerceIn(150.dp, 320.dp)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("GRADELAB PRO", color = ProAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = dismiss, enabled = !busy,
                                modifier = Modifier.size(48.dp).background(Color.White.copy(alpha = .07f), CircleShape),
                                contentPadding = PaddingValues(0.dp)) {
                                Text("×", color = Color.White, fontSize = 28.sp, modifier = Modifier.semantics { contentDescription = activity.getString(R.string.ui_close_paywall) })
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Comparison(Modifier.fillMaxWidth().heightIn(max = heroHeight).aspectRatio(1.5f))
                            Text(stringResource(R.string.ui_drag_to_compare_every_look_in_gradelab), color = Secondary,
                                fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(when {
                                store.hasPro -> R.string.ui_you_re_ready_to_create
                                cameraRecording -> R.string.camera_record_pro
                                else -> R.string.ui_your_color_without_limits
                            }),
                                color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold, lineHeight = 37.sp)
                            Text(if (store.hasPro && store.hasLifetime) stringResource(R.string.ui_lifetime_pro_is_yours_thank_you_for)
                                else if (store.hasPro && store.hasSubscription) stringResource(R.string.ui_your_subscription_unlocks_every_pro_feature)
                                else store.requestedFeature ?: stringResource(R.string.ui_make_every_frame_your_own_with_gradelab), color = Secondary, fontSize = 16.sp)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (!cameraRecording) {
                                Benefit(WorkspaceGlyphKind.Photo, stringResource(R.string.ui_pro_camera_recording), cameraDetail)
                            }
                            Benefit(WorkspaceGlyphKind.Look, stringResource(R.string.ui_color_with_character), stringResource(R.string.ui_cinema_dna_reference_matching_premium_looks_and))
                            Benefit(WorkspaceGlyphKind.Timeline, stringResource(R.string.ui_a_professional_finish), stringResource(R.string.ui_4k_and_original_resolution_export_your_own))
                            Benefit(WorkspaceGlyphKind.Title, stringResource(R.string.ui_make_it_personal), stringResource(R.string.ui_import_custom_fonts_for_your_titles))
                        }
                        if (store.hasPro) {
                            Button(onClick = dismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.ui_back_to_creating)) }
                            if (store.hasSubscription) TextButton(onClick = { uri.openUri(manage) }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.ui_manage_subscription))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                ProPlan.entries.forEach { plan ->
                                    PlanCard(plan, store.prices[plan], selection == plan, !busy) { selection = plan }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { store.purchase(activity, selection) }, enabled = price != null && !busy && !store.checkingAccess && !store.testingFreeVersion,
                                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ProAccent, contentColor = Color.Black)) {
                                    if (busy || store.checkingAccess) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                                    Text(if (price == null) { if (store.loading) stringResource(R.string.ui_loading_prices) else stringResource(R.string.ui_plan_unavailable) }
                                        else if (selection == ProPlan.Lifetime) stringResource(R.string.ui_unlock_lifetime_1_s, price.formatted)
                                        else stringResource(R.string.ui_subscribe_1_s_2_s, price.formatted, stringResource(selection.billingUnit)),
                                        fontWeight = FontWeight.SemiBold)
                                }
                                Text(if (store.testingFreeVersion) stringResource(R.string.ui_checkout_and_restore_are_off_while_you)
                                    else if (selection == ProPlan.Lifetime) stringResource(R.string.ui_one_purchase_no_subscription)
                                    else stringResource(R.string.ui_payment_is_charged_to_your_google_play),
                                    color = Secondary, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            }
                            Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = .04f), RoundedCornerShape(14.dp)).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.ui_made_by_one_person), color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(stringResource(R.string.ui_gradelab_is_an_independent_app_pro_supports), color = Secondary, fontSize = 12.sp)
                            }
                        }
                        store.message?.let { Text(stringResource(it), color = ProAccent, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                        if (store.prices.size < ProPlan.entries.size && !store.loading) {
                            TextButton(onClick = store::refresh, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ui_retry_loading_prices)) }
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            TextButton(onClick = store::restore, enabled = !busy && !store.checkingAccess && !store.testingFreeVersion) { Text(stringResource(R.string.ui_restore_purchases)) }
                            TextButton(onClick = { uri.openUri("${Site}terms.html") }) { Text(stringResource(R.string.ui_terms)) }
                            TextButton(onClick = { uri.openUri("${Site}privacy.html") }) { Text(stringResource(R.string.ui_privacy)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Benefit(symbol: WorkspaceGlyphKind, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        WorkspaceGlyph(symbol, ProAccent, Modifier.size(26.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Secondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

// The launch offer uses the same US reference as iOS. Only Play supplies the actual charge.
private val StandardLifetimeUSD = BigDecimal("34.99")

internal fun ProPlan.standardPriceLabel(currency: String, micros: Long): String? {
    if (this != ProPlan.Lifetime || micros <= 0 || currency.isBlank()) return null
    if (currency == "USD" && BigDecimal.valueOf(micros, 6) >= StandardLifetimeUSD) return null
    return if (currency == "USD") "\$$StandardLifetimeUSD" else "US\$$StandardLifetimeUSD"
}

@Composable
private fun PlanCard(plan: ProPlan, price: ProPrice?, selected: Boolean, enabled: Boolean, select: () -> Unit) {
    val standard = price?.let { plan.standardPriceLabel(it.currency, it.micros) }
    val standardLabel = stringResource(R.string.ui_standard_us_price_1_s, standard.orEmpty())
    val sale = standard != null
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) ProAccent.copy(alpha = .09f) else Color.White.copy(alpha = .035f))
            .border(if (selected) 1.5.dp else 1.dp, if (selected) ProAccent else Color.White.copy(alpha = .1f), shape)
            .selectable(selected = selected, enabled = enabled && price != null, role = Role.RadioButton, onClick = select)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (selected) "◉" else "○", color = if (selected) ProAccent else Secondary, fontSize = 24.sp)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (sale) Text(stringResource(R.string.ui_launch_sale), color = Color.Black, fontSize = 10.sp, lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.background(ProGold, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp))
                Text(stringResource(plan.title), color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(stringResource(plan.period), color = Secondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                if (standard != null) {
                    Text(standard, color = Secondary, fontSize = 14.sp, lineHeight = 18.sp,
                        textDecoration = TextDecoration.LineThrough,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = standardLabel })
                }
                Text(price?.formatted ?: stringResource(R.string.camera_unavailable), color = Color.White,
                    fontSize = if (sale) 20.sp else 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Comparison(modifier: Modifier) {
    val description = stringResource(R.string.home_compare_label)
    var split by rememberSaveable { mutableFloatStateOf(.5f) }
    BoxWithConstraints(modifier.clip(RoundedCornerShape(18.dp)).border(1.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(18.dp))) {
        val width = constraints.maxWidth.toFloat()
        val image = Modifier.fillMaxSize().graphicsLayer {
            scaleX = 1.25f
            scaleY = 1.25f
            transformOrigin = TransformOrigin(.54f, .38f)
        }
        Image(painterResource(R.drawable.paywall_after), null, image.offset(x = -maxWidth * .032f, y = maxHeight * .045f), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * split) { this@drawWithContent.drawContent() } }) {
            Image(painterResource(R.drawable.paywall_before), null, image, contentScale = ContentScale.Crop)
        }
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (label in listOf(R.string.onboarding_before, R.string.onboarding_after)) Text(stringResource(label), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.alpha(if (label == R.string.onboarding_before && split <= .18f || label == R.string.onboarding_after && split >= .82f) 0f else 1f)
                    .background(Color.Black.copy(alpha = .45f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp))
        }
        Canvas(Modifier.fillMaxSize().pointerInput(width) {
            detectHorizontalDragGestures { change, _ ->
                change.consume()
                split = (change.position.x / width).coerceIn(0f, 1f)
            }
        }.semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(split, 0f..1f)
            setProgress {
                split = it.coerceIn(0f, 1f)
                true
            }
        }) {
            val x = size.width * split
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            drawCircle(Color.White, 17.dp.toPx(), Offset(x, size.height / 2))
            drawLine(Color.DarkGray, Offset(x - 7.dp.toPx(), size.height / 2), Offset(x + 7.dp.toPx(), size.height / 2), 2.dp.toPx())
            for (direction in listOf(-1, 1)) {
                val tip = Offset(x + direction * 7.dp.toPx(), size.height / 2)
                val back = x + direction * 3.dp.toPx()
                drawLine(Color.DarkGray, tip, Offset(back, size.height / 2 - 4.dp.toPx()), 2.dp.toPx())
                drawLine(Color.DarkGray, tip, Offset(back, size.height / 2 + 4.dp.toPx()), 2.dp.toPx())
            }
        }
    }
}
