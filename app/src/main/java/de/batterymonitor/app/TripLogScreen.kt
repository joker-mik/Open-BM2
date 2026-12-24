package de.batterymonitor.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TripsBackground = Color(0xFF07090C)
private val TripRowBackground = Color(0xFF282828)
private val CalendarBackground = Color(0xFF15191F)
private val TripAccent = Color(0xFF4AA8FF)
private val TripDayHeader = Color(0xFFFF6A00)
private val TripSeparator = Color(0xFF515151)

@Composable
internal fun TripLogScreen(vm: Bm2ViewModel, pad: PaddingValues, german: Boolean) {
    fun tr(de: String, en: String) = if (german) de else en
    val snapshot by vm.state.collectAsState()
    val address = vm.preferredAddress
    val zone = ZoneId.systemDefault()
    // F5 updates must not repeatedly regroup an unchanged history. Filtering never sends BLE commands.
    val trips = remember(snapshot.storedHistory, snapshot.deviceAddress, address) {
        if (address != null && snapshot.deviceAddress.equals(address, true)) vm.trips() else emptyList()
    }
    val recorded = remember(trips, zone) { tripDaysWithCounts(trips, zone) }
    var selectedDayNumber by rememberSaveable(address) { mutableStateOf<Long?>(null) }
    var showCalendar by rememberSaveable(address) { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val selectedDay = selectedDayNumber?.let(LocalDate::ofEpochDay)
    val visibleTrips = remember(trips, selectedDay, zone) { filterTripsByDay(trips, selectedDay, zone) }
    val grouped = remember(visibleTrips, zone) { visibleTrips.groupBy { tripStartDay(it, zone) } }
    val listState = rememberLazyListState()
    LaunchedEffect(selectedDayNumber, address) { listState.scrollToItem(0) }

    Bm2PullToRefresh(vm, snapshot, HistorySyncScope.HISTORY_ONLY, german,
        modifier = Modifier.fillMaxSize().padding(pad).background(TripsBackground)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(selectedDay?.let(::formatTripDay) ?: tr("Alle Tage", "All days"),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val count = visibleTrips.size
                    Text("$count ${if (count == 1) tr("Fahrt", "trip") else tr("Fahrten", "trips")}",
                        color = Color.Gray, fontSize = 11.sp)
                }
                if (selectedDay != null) {
                    TextButton(onClick = { selectedDayNumber = null }) {
                        Text(tr("Alle Tage", "All days"), fontSize = 13.sp)
                    }
                }
                TestHelpButton(tr("Hilfe zur Fahrtenermittlung", "Trip detection help")) { showHelp = true }
                IconButton(
                    onClick = { showCalendar = true },
                    enabled = recorded.isNotEmpty(),
                    modifier = Modifier.semantics {
                        contentDescription = tr("Fahrten nach Tag filtern", "Filter trips by day")
                    },
                ) {
                    Icon(painterResource(R.drawable.ic_trip_filter), contentDescription = null,
                        tint = if (recorded.isEmpty()) Color.DarkGray else if (selectedDay != null) TripAccent else Color.LightGray,
                        modifier = Modifier.size(24.dp))
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(), state = listState,
                contentPadding = PaddingValues(bottom = 18.dp),
            ) {
                if (visibleTrips.isEmpty()) item(key = "empty") {
                    Text(
                        if (selectedDay == null) tr("Noch keine Fahrten gespeichert.", "No trips saved yet.")
                        else tr("Für diesen Tag sind keine Fahrten gespeichert.", "No trips saved for this day."),
                        modifier = Modifier.padding(20.dp), color = Color.LightGray, fontSize = 14.sp,
                    )
                }
                grouped.forEach { (day, dayTrips) ->
                    item(key = "day-${day.toEpochDay()}") {
                        Box(Modifier.fillMaxWidth().background(TripDayHeader).padding(horizontal = 18.dp, vertical = 2.dp)) {
                            Text(formatTripDay(day), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = Color.White, modifier = Modifier.semantics { heading() })
                        }
                    }
                    dayTrips.forEachIndexed { index, trip ->
                        item(key = "trip-${day.toEpochDay()}-${trip.startMillis}-${trip.endMillis}-$index") {
                            Column(Modifier.fillMaxWidth().background(TripRowBackground)) {
                                val fields: @Composable () -> Unit = {
                                    Text("${tr("Start", "Start")}: ${formatTripTime(trip.startMillis, zone, german)}",
                                        fontSize = 16.sp, lineHeight = 21.sp)
                                    Text("${tr("Ende", "End")}: ${formatTripEnd(trip, zone, german)}",
                                        fontSize = 16.sp, lineHeight = 21.sp)
                                    Text("${tr("Dauer", "Duration")}: ${trip.durationMinutes} ${tr("Min", "min")}",
                                        fontSize = 16.sp, lineHeight = 21.sp)
                                }
                                val row = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp)
                                if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) {
                                    Row(row, horizontalArrangement = Arrangement.SpaceBetween) { fields() }
                                } else {
                                    Column(row, verticalArrangement = Arrangement.spacedBy(3.dp)) { fields() }
                                }
                                if (index < dayTrips.lastIndex) {
                                    HorizontalDivider(Modifier.padding(horizontal = 18.dp), thickness = 0.5.dp, color = TripSeparator)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false },
        title = { Text(tr("Fahrtenermittlung", "Trip detection")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Aufzeichnung", "Recording"), fontWeight = FontWeight.Bold)
                Text(tr("Die Fahrten werden anhand der vom BM2 gespeicherten Motorstart- und Motor-Aus-Ereignisse ermittelt. Es werden nur abgeschlossene Fahrten angezeigt.",
                    "Trips are derived from the engine-start and engine-stop events stored by the BM2. Only completed trips are shown."))
                Text(tr("Zeitliche Genauigkeit", "Timing accuracy"), fontWeight = FontWeight.Bold)
                Text(tr("Der BM2 speichert seine History im Zwei-Minuten-Raster. Start- und Endzeit werden geschätzt; die Dauer ergibt sich aus der Anzahl der Slots. Bei Zeitkorrekturen kann die Dauer geringfügig von der Differenz der angezeigten Zeiten abweichen. Kurze Motorunterbrechungen werden möglicherweise nicht als separate Fahrten erkannt.",
                    "The BM2 stores history in two-minute slots. Start and end times are estimates; duration comes from the number of slots. Clock corrections can make it differ slightly from the displayed time difference. Brief engine interruptions may not be recognized as separate trips."))
                Text(tr("Aktualisierung", "Refresh"), fontWeight = FontWeight.Bold)
                Text(tr("Nach dem Abstellen des Motors kann es einige Minuten dauern, bis die Fahrt in der History verfügbar ist. Ziehe die Ansicht nach unten, um die Daten bei erreichbarem BM2 zu aktualisieren.",
                    "After stopping the engine, it may take a few minutes for the trip to become available in history. Pull down to refresh the data when the BM2 is in range."))
            }
        },
        confirmButton = { TextButton(onClick = { showHelp = false }) { Text(tr("Schließen", "Close")) } },
    )
    if (showCalendar) {
        TripDayFilterDialog(
            recordedDays = recorded, selectedDay = selectedDay, german = german,
            onSelect = { selectedDayNumber = it.toEpochDay(); showCalendar = false },
            onAllDays = { selectedDayNumber = null; showCalendar = false },
            onDismiss = { showCalendar = false },
        )
    }
}

@Composable
private fun TripDayFilterDialog(
    recordedDays: Map<LocalDate, Int>, selectedDay: LocalDate?, german: Boolean,
    onSelect: (LocalDate) -> Unit, onAllDays: () -> Unit, onDismiss: () -> Unit,
) {
    fun tr(de: String, en: String) = if (german) de else en
    val today = LocalDate.now()
    val initialMonth = initialTripCalendarMonth(selectedDay, recordedDays.keys, today)
    var monthText by rememberSaveable { mutableStateOf(initialMonth.toString()) }
    val month = YearMonth.parse(monthText)
    val firstMonth = minOf(YearMonth.from(recordedDays.keys.minOrNull() ?: today), initialMonth)
    val lastMonth = maxOf(YearMonth.from(recordedDays.keys.maxOrNull() ?: today), initialMonth)
    val cells = remember(month) { tripCalendarCells(month) }
    val monthFormat = remember(german) { DateTimeFormatter.ofPattern("MMMM uuuu", if (german) Locale.GERMAN else Locale.ENGLISH) }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(20.dp), color = CalendarBackground,
            modifier = Modifier.padding(horizontal = 12.dp).widthIn(max = 440.dp).fillMaxWidth().heightIn(max = maxHeight),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Tag auswählen", "Select day"), fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() })
                    TextButton(onClick = onDismiss) { Text(tr("Schließen", "Close"), fontSize = 13.sp) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { monthText = month.minusMonths(1).toString() }, enabled = month > firstMonth,
                        modifier = Modifier.semantics { contentDescription = tr("Vorheriger Monat", "Previous month") }) {
                        Text("‹", fontSize = 30.sp, color = if (month > firstMonth) TripAccent else Color.DarkGray)
                    }
                    Text(month.format(monthFormat), modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { monthText = month.plusMonths(1).toString() }, enabled = month < lastMonth,
                        modifier = Modifier.semantics { contentDescription = tr("Nächster Monat", "Next month") }) {
                        Text("›", fontSize = 30.sp, color = if (month < lastMonth) TripAccent else Color.DarkGray)
                    }
                }
                val weekdays = if (german) listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
                    else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 12.sp, color = Color.Gray) }
                }
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            if (day == null) Spacer(Modifier.weight(1f).height(48.dp))
                            else {
                                val count = recordedDays[day] ?: 0
                                val hasRecords = count > 0
                                val isSelected = day == selectedDay
                                val dayDescription = "${formatTripDay(day)}, " +
                                    if (hasRecords) "$count ${if (count == 1) tr("Fahrt", "trip") else tr("Fahrten", "trips")}" else tr("keine Fahrten", "no trips")
                                Column(
                                    Modifier.weight(1f).heightIn(min = 48.dp).padding(2.dp)
                                        .background(if (isSelected) TripAccent else Color.Transparent, RoundedCornerShape(10.dp))
                                        .then(if (day == today) Modifier.border(1.dp, TripAccent.copy(alpha = 0.65f), RoundedCornerShape(10.dp)) else Modifier)
                                        .clickable(enabled = hasRecords, role = Role.Button, onClick = { onSelect(day) })
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = dayDescription
                                            selected = isSelected
                                        }
                                        .padding(vertical = 5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(day.dayOfMonth.toString(), fontSize = 15.sp,
                                        fontWeight = if (hasRecords) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) Color.Black else if (hasRecords) Color.White else Color.Gray.copy(alpha = 0.6f))
                                    Spacer(Modifier.height(3.dp))
                                    Box(Modifier.size(5.dp).background(
                                        if (!hasRecords) Color.Transparent else if (isSelected) Color.Black else TripAccent, CircleShape))
                                }
                            }
                        }
                    }
                }
                Row(Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(TripAccent, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Tage mit Fahrten", "Days with trips"), color = Color.LightGray, fontSize = 12.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onAllDays) { Text(tr("Alle Tage anzeigen", "Show all days")) }
                }
            }
        }
    }
}
