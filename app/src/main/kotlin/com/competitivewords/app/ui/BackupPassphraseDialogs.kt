package com.competitivewords.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R

/**
 * Asks for an optional passphrase before a backup is exported. A blank passphrase keeps the
 * identity key unencrypted, as before; a non-blank one must be typed twice.
 */
@Composable
fun BackupExportPassphraseDialog(
    onContinue: (CharArray?) -> Unit,
    onDismiss: () -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = passphrase.isNotEmpty() && confirm != passphrase
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.backup_passphrase_export_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(tr(R.string.backup_passphrase_export_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(tr(R.string.backup_passphrase_optional_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (passphrase.isNotEmpty()) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text(tr(R.string.backup_passphrase_confirm_label)) },
                        singleLine = true,
                        isError = mismatch && confirm.isNotEmpty(),
                        supportingText = if (mismatch && confirm.isNotEmpty()) {
                            { Text(tr(R.string.backup_passphrase_mismatch)) }
                        } else null,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !mismatch,
                onClick = { onContinue(passphrase.takeIf { it.isNotEmpty() }?.toCharArray()) }
            ) { Text(tr(R.string.backup_passphrase_continue)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_cancel)) }
        }
    )
}

/** Asks for the passphrase of a backup whose identity key is encrypted. */
@Composable
fun BackupRestorePassphraseDialog(
    wrongPassphrase: Boolean,
    onRestore: (CharArray) -> Unit,
    onDismiss: () -> Unit
) {
    var passphrase by remember(wrongPassphrase) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.backup_passphrase_restore_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr(R.string.backup_passphrase_restore_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(tr(R.string.backup_passphrase_label)) },
                    singleLine = true,
                    isError = wrongPassphrase,
                    supportingText = if (wrongPassphrase) {
                        { Text(tr(R.string.backup_passphrase_wrong)) }
                    } else null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = passphrase.isNotEmpty(),
                onClick = { onRestore(passphrase.toCharArray()) }
            ) { Text(tr(R.string.backup_import_btn)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_cancel)) }
        }
    )
}
