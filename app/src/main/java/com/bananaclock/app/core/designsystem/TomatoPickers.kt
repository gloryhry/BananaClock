@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bananaclock.app.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun TomatoDatePickerDialog(initialDate: LocalDate, onDismiss: () -> Unit, onConfirm: (LocalDate) -> Unit) {
    // Material's date values are UTC midnights, not instants in the device zone.
    val date = initialDate.coerceIn(LocalDate.of(1900, 1, 1), LocalDate.of(2100, 12, 31))
    val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(onDismissRequest = onDismiss, confirmButton = {
        TextButton(enabled = state.selectedDateMillis != null, onClick = {
            state.selectedDateMillis?.let { onConfirm(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
            onDismiss()
        }) { Text("确定") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }) { DatePicker(state) }
}

@Composable
fun TomatoTimePickerDialog(initialHour: Int, initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int, Int) -> Unit) {
    val state = rememberTimePickerState(initialHour.coerceIn(0, 23), initialMinute.coerceIn(0, 59), is24Hour = true)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("选择时间") }, text = {
        Box(Modifier.verticalScroll(rememberScrollState())) { TimePicker(state, layoutType = TimePickerLayoutType.Vertical) }
    }, confirmButton = {
        TextButton(onClick = { onConfirm(state.hour, state.minute); onDismiss() }) { Text("确定") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
