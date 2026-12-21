package com.example.tail.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The countdown length as three clock-style inputs — **hours, minutes,
 * seconds** — shared by the first-tap length dialog and the edit-mode
 * "Habit Timer" section. Each field takes up to two digits; the texts are
 * owned by the caller and validated with [countdownSecondsOf].
 */
@Composable
internal fun CountdownLengthFields(
    hours: String,
    minutes: String,
    seconds: String,
    onHoursChange: (String) -> Unit,
    onMinutesChange: (String) -> Unit,
    onSecondsChange: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CountdownDigitField(hours, "Hours", onHoursChange, Modifier.weight(1f))
        CountdownDigitField(minutes, "Minutes", onMinutesChange, Modifier.weight(1f))
        CountdownDigitField(seconds, "Seconds", onSecondsChange, Modifier.weight(1f))
    }
}

/** Digits only, at most [count] — what a clock field accepts as it is typed. */
internal fun countdownFieldInput(raw: String, count: Int = 2): String =
    raw.filter { it.isDigit() }.take(count)

@Composable
private fun CountdownDigitField(
    value: String,
    label: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(countdownFieldInput(it)) },
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color(0xFFFFAA00),
            unfocusedTextColor = Color(0xFFFFAA00),
            focusedBorderColor = Color(0xFFFFAA00),
            unfocusedBorderColor = Color(0xFF5A3A00)
        ),
        textStyle = TextStyle(fontSize = 12.sp)
    )
}
