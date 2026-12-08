package com.exceltomsg.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.exceltomsg.app.ui.ExcelToMsgScreen
import com.exceltomsg.app.ui.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val state by viewModel.uiState.collectAsState()
            val context = LocalContext.current

            val filePickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.loadFromFileUri(uri)
                }
            }

            val smsPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.startDirectSmsBatch()
                } else {
                    Toast.makeText(
                        context,
                        "SEND_SMS permission is required for Direct SMS. You can also use 'SMS App' mode.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            MaterialTheme(colorScheme = lightColorScheme()) {
                ExcelToMsgScreen(
                    state = state,
                    onPickFile = {
                        filePickerLauncher.launch(
                            arrayOf(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "text/csv",
                                "text/comma-separated-values",
                                "application/csv",
                                "*/*"
                            )
                        )
                    },
                    onGoogleUrlChange = viewModel::updateGoogleSheetUrl,
                    onLoadGoogleSheet = viewModel::loadFromGoogleSheet,
                    onSelectPhoneSheet = viewModel::selectPhoneSheet,
                    onSelectMessageSheet = viewModel::selectMessageSheet,
                    onTogglePhoneHeader = viewModel::togglePhoneHasHeader,
                    onToggleMessageHeader = viewModel::toggleMessageHasHeader,
                    onSelectPhoneColumn = viewModel::setPhoneColumn,
                    onSelectMessageColumn = viewModel::setMessageColumn,
                    onSwapSources = viewModel::swapPhoneAndMessageSources,
                    onToggleRepeatSingleMessage = viewModel::toggleRepeatSingleMessage,
                    onCountInputChange = viewModel::updateSelectCountInput,
                    onApplyFirstN = viewModel::applySelectFirstN,
                    onRangeStartChange = viewModel::updateRangeStartInput,
                    onRangeEndChange = viewModel::updateRangeEndInput,
                    onApplyRange = viewModel::applySelectRange,
                    onSelectAll = viewModel::selectAllRows,
                    onClearAll = viewModel::clearRowSelection,
                    onToggleRow = viewModel::toggleRowSelected,
                    onSendModeChange = viewModel::setSendMode,
                    onDelayChange = viewModel::setDelaySeconds,
                    onStartDirectSms = {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.SEND_SMS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            viewModel.startDirectSmsBatch()
                        } else {
                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                        }
                    },
                    onStopSending = viewModel::stopSending,
                    onOpenNextExternal = viewModel::openNextExternalRow,
                    onOpenRowExternal = viewModel::openExternalForRow,
                    onResetStatuses = viewModel::resetAllStatuses,
                    onDismissError = viewModel::dismissError
                )
            }
        }
    }
}
