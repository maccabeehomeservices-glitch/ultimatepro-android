package com.ultimatepro.ui.dashboard

import com.ultimatepro.ui.common.AppButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Locale
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.*
import com.ultimatepro.ui.common.*
import com.ultimatepro.ui.maps.MapViewModel
import com.ultimatepro.ui.maps.jobStatusHue
import com.ultimatepro.ui.memberships.MembershipViewModel
import java.util.Calendar
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip

/** David 2026-12-23: Completion Rate on the Home card = this month (jobs made this month, share completed), like Reports. */
private fun completionRate(r: com.ultimatepro.domain.model.DashboardResponse?): String {
    val pct = r?.home?.completion_rate_this_month_pct ?: r?.jobs?.completion_rate_pct ?: return "0%"
    return if (pct % 1.0 == 0.0) "${pct.toInt()}%" else "${"%.1f".format(pct)}%"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onJobClick:      (String) -> Unit,
    onAllJobs:       () -> Unit,
    onLiveMap:       () -> Unit,
    onPhone:         () -> Unit,
    onPasteTicket:   (String) -> Unit = {},
    onCustomer:      (String) -> Unit = {},
    onNotifications: () -> Unit = {},
    onNewJob:        () -> Unit = {},
    vm:         DashboardViewModel  = hiltViewModel(),
    mapVm:      MapViewModel        = hiltViewModel(),
    membershipVm: MembershipViewModel = hiltViewModel(),
    tsVm:       TimesheetViewModel  = hiltViewModel()
) {
    val state     by vm.state.collectAsState()
    val mapJobs   by mapVm.jobs.collectAsState()
    val fixJobs   by mapVm.fixJobs.collectAsState()
    val fixTotal  by mapVm.fixTotal.collectAsState()
    var showFix   by remember { mutableStateOf(false) }
    val mapTotal  by mapVm.jobTotal.collectAsState()   // David 2026-12-23: the server's count, same as web
    val dueSoon   by membershipVm.dueSoon.collectAsState()
    val tsStatus  by tsVm.timesheetStatus.collectAsState()
    val tsMsg     by tsVm.message.collectAsState()
    val clipboard =  LocalClipboardManager.current
    var showVoiceJob by remember { mutableStateOf(false) }   // Voice to job (2026-12-14)
    val canSpeak = com.ultimatepro.ui.common.speechAvailable()
    if (showVoiceJob) com.ultimatepro.ui.common.VoiceJobDialog(onDismiss = { showVoiceJob = false },
        onFill = { words -> showVoiceJob = false; onPasteTicket(words) })
    val density   = LocalDensity.current
    val snack     = remember { SnackbarHostState() }

    LaunchedEffect(tsMsg) { tsMsg?.let { snack.showSnackbar(it); tsVm.clearMsg() } }
    // A failed numbers report shows as a note; Home (map, active jobs) still draws.
    LaunchedEffect(state.error) { state.error?.let { snack.showSnackbar("Could not load your numbers: $it") } }
    val canCreateJob = com.ultimatepro.domain.model.canDo(state.perms, "create_jobs")

    // Refresh map pins, due-soon memberships, and timesheet status when the screen resumes
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mapVm.refresh()
                membershipVm.loadDueSoon()
                tsVm.loadStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Elapsed time counter: updates every 30 seconds while clocked in
    var elapsedMinutes by remember { mutableIntStateOf(0) }
    LaunchedEffect(tsStatus?.clockInAt, tsStatus?.clockedIn) {
        val clockInAt = tsStatus?.clockInAt
        if (tsStatus?.clockedIn == true && !clockInAt.isNullOrBlank()) {
            while (true) {
                elapsedMinutes = dashboardCalcElapsedMinutes(clockInAt)
                delay(30_000L)
            }
        } else {
            elapsedMinutes = 0
        }
    }

    var showClockOutDialog by remember { mutableStateOf(false) }
    var showClockInDialog  by remember { mutableStateOf(false) }

    // Notification unread count — poll every 30 s
    var notifUnread by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val res = vm.getNotificationUnreadCount()
                notifUnread = res
            } catch (_: Exception) {}
            delay(30_000L)
        }
    }

    val isClockedIn = tsStatus?.clockedIn == true
    val elapsedHrs  = elapsedMinutes / 60
    val elapsedMins = elapsedMinutes % 60
    val elapsedText = if (elapsedHrs > 0) "${elapsedHrs}h ${elapsedMins}m" else "${elapsedMins}m"

    val camState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(36.8529, -75.9780), 10f)
    }
    var mapReady      by remember { mutableStateOf(false) }
    var hasAutoZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(mapJobs, mapReady) {
        if (!mapReady || hasAutoZoomed || mapJobs.isEmpty()) return@LaunchedEffect
        hasAutoZoomed = true
        val paddingPx = with(density) { 60.dp.roundToPx() }
        if (mapJobs.size == 1) {
            camState.animate(CameraUpdateFactory.newLatLngZoom(mapJobs[0].latLng, 12f))
        } else {
            val builder = LatLngBounds.Builder()
            mapJobs.forEach { builder.include(it.latLng) }
            try {
                camState.animate(CameraUpdateFactory.newLatLngBounds(builder.build(), paddingPx))
            } catch (_: Exception) {
                camState.animate(CameraUpdateFactory.newLatLngZoom(mapJobs[0].latLng, 11f))
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        // David 2026-12-23: one line each so the top bar never cuts them off.
                        com.ultimatepro.ui.common.FitText("${greeting()}, ${state.user?.first_name ?: "there"} 👋",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        com.ultimatepro.ui.common.FitText(if (state.report?.scope == "own") "Your numbers and your jobs." else "Here's your business today", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    // QA#27: the badge sits on the bell icon itself (BadgedBox inside the 48dp
                    // touch target), not on the corner of the touch target.
                    // David 2026-12-23: the 48dp button no longer clips, so a "99+" badge shows whole
                    // (IconButton clips to its circle and cut it to "99").
                    Box(
                        Modifier.size(48.dp).clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = androidx.compose.material.ripple.rememberRipple(bounded = false, radius = 24.dp),
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClick = onNotifications,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        BadgedBox(
                            badge = {
                                if (notifUnread > 0) Badge { com.ultimatepro.ui.common.BadgeCount(notifUnread) }
                            }
                        ) {
                            Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_bell), "Notifications")
                        }
                    }
                    // David 2026-12-23: the full map opens from the icon on the map; no second copy up here.
                    Spacer(Modifier.width(12.dp))   // room for the bell badge ("99+") next to the clock
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (isClockedIn) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable {
                                if (isClockedIn) showClockOutDialog = true
                                else showClockInDialog = true
                            }
                    ) {
                        Icon(
                            androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_clock),
                            contentDescription = if (isClockedIn) "Clock Out" else "Clock In",
                            tint = if (isClockedIn) Color.White
                                   else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = { vm.load() }) { Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh), "Refresh") }
                }
            )
        }
    ) { padding ->
        when {
            state.loading  -> LoadingView()
            else -> {
                val r = state.report
                val secondChance = r?.second_chance?.total ?: 0   // QA#78: server sends total (same as web)

                val mapCtx = androidx.compose.ui.platform.LocalContext.current
                val darkMap = MaterialTheme.colorScheme.background == Color(0xFF141419)
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {

                        // ── Header shine hairline ─────────────────────────
                        ShineHairline()
                        Spacer(Modifier.height(10.dp))
                        // David's 84: job offers made to you by auto dispatch (hidden when none).
                        com.ultimatepro.ui.dashboard.MyOffersCard()

                        // ── Stat cards — slim, 3-across (2 rows of 3) ─────
                        val kpiValues = com.ultimatepro.ui.common.rememberFitGroup(); val kpiTitles = com.ultimatepro.ui.common.rememberFitGroup()
                        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiTile("Revenue", if (r?.money_hidden == true) "Hidden" else formatMoney(r?.revenue?.this_month ?: 0.0), Icons.Default.AttachMoney, AppColors.Blue, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                                KpiTile("Jobs Today", "${r?.home?.jobs_today ?: r?.jobs?.total ?: 0}", Icons.Default.Work, AppColors.Purple, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                                KpiTile("Completed", "${r?.home?.completed_this_month ?: r?.jobs?.completed ?: 0}", Icons.Default.CheckCircle, AppColors.Green, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                            }
                            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                KpiTile("In Progress", "${r?.home?.in_progress_now ?: r?.jobs?.in_progress ?: 0}", Icons.Default.PlayArrow, AppColors.Orange, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                                KpiTile("Missed Calls", "${r?.calls?.missed ?: 0}", Icons.Default.PhoneMissed, AppColors.Red, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                                KpiTile("Completion Rate", completionRate(r), Icons.Default.Percent, AppColors.Gold, modifier = Modifier.weight(1f).fillMaxHeight(), valueGroup = kpiValues, titleGroup = kpiTitles)
                            }
                        }
                        Spacer(Modifier.height(10.dp))

                        // ── Second-chance banner ──────────────────────────
                        if (secondChance > 0) {
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                shape    = RoundedCornerShape(14.dp),
                                colors   = CardDefaults.cardColors(containerColor = AppColors.Gold.copy(alpha = 0.12f)),
                                onClick  = onPhone
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Replay, null, tint = AppColors.Gold, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("$secondChance unbooked calls need follow-up",
                                            fontWeight = FontWeight.SemiBold, color = AppColors.Gold,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = AppColors.Gold)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        // ── Membership Due Soon ───────────────────────────
                        if (dueSoon.isNotEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                shape    = RoundedCornerShape(14.dp),
                                colors   = CardDefaults.cardColors(containerColor = AppColors.Purple.copy(alpha = 0.10f))
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Default.Autorenew, null, tint = AppColors.Purple, modifier = Modifier.size(18.dp))
                                        Text(
                                            "${dueSoon.size} membership service${if (dueSoon.size != 1) "s" else ""} due soon",
                                            fontWeight = FontWeight.SemiBold,
                                            color = AppColors.Purple,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    dueSoon.take(3).forEach { item ->
                                        Row(
                                            Modifier.fillMaxWidth().clickable { onCustomer(item.customerId) }.padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(item.customerName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                            Text(
                                                item.nextJobDate ?: "Due",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (dueSoon.size > 3) {
                                        Text("+${dueSoon.size - 3} more", style = MaterialTheme.typography.labelSmall, color = AppColors.Purple)
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        // Clock in / out confirmation dialogs
                        if (showClockInDialog) {
                            AlertDialog(
                                onDismissRequest = { showClockInDialog = false },
                                title            = { Text("Clock In") },
                                text             = { Text("Clock In? This will start tracking your work hours.") },
                                confirmButton    = {
                                    AppButton(onClick = { tsVm.clockIn(); showClockInDialog = false }, label = "Clock In", labelColor = AppColors.Green)
                                },
                                dismissButton    = {
                                    AppButton(onClick = { showClockInDialog = false }, label = "Cancel")
                                }
                            )
                        }
                        if (showClockOutDialog) {
                            AlertDialog(
                                onDismissRequest = { showClockOutDialog = false },
                                title            = { Text("Clock Out") },
                                text             = {
                                    Text("Clock out now? You've been working for $elapsedText.")
                                },
                                confirmButton    = {
                                    AppButton(onClick = { tsVm.clockOut(); showClockOutDialog = false }, label = "Clock Out", labelColor = AppColors.Red)
                                },
                                dismissButton    = {
                                    AppButton(onClick = { showClockOutDialog = false }, label = "Cancel")
                                }
                            )
                        }

                        // ── Map — large, fixed height, themed pearl/obsidian style ──
                        Box(Modifier.fillMaxWidth().height(360.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp))) {
                            GoogleMap(
                                modifier            = Modifier.fillMaxSize(),
                                cameraPositionState = camState,
                                properties          = MapProperties(
                                    mapType = MapType.NORMAL,
                                    mapStyleOptions = com.google.android.gms.maps.model.MapStyleOptions.loadRawResourceStyle(
                                        mapCtx, if (darkMap) com.ultimatepro.R.raw.map_style_obsidian else com.ultimatepro.R.raw.map_style_light
                                    )
                                ),
                                uiSettings          = MapUiSettings(
                                    zoomGesturesEnabled     = true,
                                    scrollGesturesEnabled   = false,
                                    rotationGesturesEnabled = false,
                                    tiltGesturesEnabled     = false,
                                    zoomControlsEnabled     = false,
                                    myLocationButtonEnabled = false
                                ),
                                onMapLoaded = { mapReady = true }
                            ) {
                                mapJobs.forEach { pin ->
                                    Marker(
                                        state   = rememberMarkerState(key = pin.job.id, position = pin.latLng),
                                        title   = pin.job.title,
                                        snippet = pin.job.customerName + if (pin.job.pin_approx) " · Approximate" else "",
                                        icon    = BitmapDescriptorFactory.defaultMarker(jobStatusHue(pin.job.status)),
                                        onClick = { onJobClick(pin.job.id); false }
                                    )
                                }
                            }

                            // "View Full Map" — top-right overlay
                            // David 2026-12-23: one way to the full map, the map icon (was in the top bar)
                            // sitting on the map, in our button frame. Spoken as "Full map".
                            AppButton(
                                onClick = onLiveMap,
                                label = "",
                                leadingIcon = Icons.Default.Map,
                                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                                    .semantics { contentDescription = "Full map"; role = androidx.compose.ui.semantics.Role.Button }
                            )

                            // Job count badge — top-left overlay
                            if (mapJobs.isNotEmpty()) {
                                Surface(
                                    modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                                    shape    = RoundedCornerShape(8.dp),
                                    color    = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
                                ) {
                                    Text(
                                        "$mapTotal active job${if (mapTotal != 1) "s" else ""}",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style    = MaterialTheme.typography.labelSmall,
                                        color    = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // New Job + Paste Ticket — both AppButton, on the map face.
                            // Voice to job: the mic sits right above Paste Ticket (three buttons in one
                            // row cut the "Paste Ticket" label on a phone).
                            // Only with "Can create new jobs" (the server refuses it too).
                            if (canCreateJob) Column(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                            if (canSpeak) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                AppButton(
                                    onClick     = { showVoiceJob = true },
                                    label       = "Speak Job",
                                    leadingIcon = Icons.Default.Mic
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AppButton(
                                    onClick     = onNewJob,
                                    label       = "New Job",
                                    leadingIcon = Icons.Default.Add,
                                    modifier    = Modifier.weight(1f)
                                )
                                AppButton(
                                    onClick        = { clipboard.getText()?.text?.takeIf { it.isNotBlank() }?.let { onPasteTicket(it) } },
                                    label          = "Paste Ticket",
                                    leadingPainter = androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_paste_ticket),
                                    modifier       = Modifier.weight(1f)
                                )
                            }
                            }
                        }
                        // David 2026-12-23: active jobs with no pin, so none drops off the map without a word.
                        if (fixTotal > 0) Text(
                            "$fixTotal job${if (fixTotal != 1) "s need" else " needs"} an address fix",
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                            color = AppColors.Orange, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            modifier = Modifier.fillMaxWidth().clickable { showFix = true }
                                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("address-fix-line")
                        )
                        if (showFix) AlertDialog(
                            onDismissRequest = { showFix = false },
                            title = { Text("Jobs that need an address fix") },
                            text = {
                                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                    Text("These active jobs are not on the map. Fix the address and the pin appears.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    fixJobs.forEach { j ->
                                        Column(Modifier.fillMaxWidth().clickable { showFix = false; onJobClick(j.id) }.padding(vertical = 10.dp)) {
                                            Text(j.job_number + (j.customerName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), fontWeight = FontWeight.SemiBold)
                                            Text(j.fullAddress.ifBlank { "No address" }, style = MaterialTheme.typography.bodySmall)
                                            Text(if (j.address_issue == "incomplete") "Address is missing a part (street, city or ZIP)" else "Address not found",
                                                style = MaterialTheme.typography.labelSmall, color = AppColors.Orange)
                                        }
                                    }
                                }
                            },
                            confirmButton = { TextButton(onClick = { showFix = false }) { Text("Close") } }
                        )
                        Spacer(Modifier.height(14.dp))

                        // ── Active Jobs (schedule) below the map ──────────
                        SectionLabel("ACTIVE JOBS", modifier = Modifier.padding(horizontal = 16.dp))
                        if (mapJobs.isEmpty()) {
                            Text(
                                "No active jobs right now.",
                                style    = MaterialTheme.typography.bodySmall,
                                color    = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        } else {
                            mapJobs.take(8).forEach { pin ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { onJobClick(pin.job.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pin.job.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1)
                                        pin.job.customerName?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        }
                                    }
                                    StatusBadge(
                                        label = (pin.job.status ?: "").replace("_", " ").replaceFirstChar { it.uppercase() },
                                        color = AppColors.jobStatus(pin.job.status),
                                        small = true
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 0..11  -> "Good morning"
    in 12..16 -> "Good afternoon"
    else      -> "Good evening"
}

private fun dashboardCalcElapsedMinutes(clockInAt: String): Int {
    val formats = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSSSS",
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss.SSSSSS",
        "yyyy-MM-dd HH:mm:ss"
    )
    val clean = clockInAt.trimEnd('Z')
    for (fmt in formats) {
        try {
            val ms = SimpleDateFormat(fmt, Locale.US).parse(clean)?.time ?: continue
            return ((System.currentTimeMillis() - ms) / 60_000L).toInt().coerceAtLeast(0)
        } catch (_: Exception) { continue }
    }
    return 0
}
