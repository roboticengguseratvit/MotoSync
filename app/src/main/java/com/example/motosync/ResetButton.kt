package com.example.motosync

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

// A button that asks "are you sure?" before running onConfirm
@Composable
fun ResetButton(
    label: String,
    message: String,
    enabled: Boolean = true,
    onConfirm: () -> Unit
) {
    var asking by remember { mutableStateOf(false) }

    OutlinedButton(onClick = { asking = true }, enabled = enabled) {
        Text(label)
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(label) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onConfirm()
                }) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }) { Text("Cancel") }
            }
        )
    }
}