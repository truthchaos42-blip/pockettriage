package com.example.textextracter

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : FragmentActivity() {

    private lateinit var viewModel: TextTriageViewModel
    private var isUnlocked by mutableStateOf(false)
    private var lockNotice by mutableStateOf("")
    private var hasDeviceLockEnrolled by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()
        viewModel = ViewModelProvider(this)[TextTriageViewModel::class.java]

        if (savedInstanceState != null) {
            isUnlocked = savedInstanceState.getBoolean(KEY_UNLOCKED, false)
        }
        handleIncomingShare(intent)

        setContent {
            TriageTheme {
                if (isUnlocked) {
                    LaunchedEffect(Unit) {
                        viewModel.consumePendingShare()
                    }
                    PocketTriageScreen(viewModel)
                } else {
                    LockedScreen(
                        notice = lockNotice,
                        hasDeviceLockEnrolled = hasDeviceLockEnrolled,
                        onUnlockClick = { promptBiometricUnlock() },
                        onOpenSecuritySettings = {
                            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        },
                        onContinueWithoutLock = { isUnlocked = true },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShare(intent)
        if (isUnlocked) {
            viewModel.consumePendingShare()
        }
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val mimeType = intent.type.orEmpty()
        if (mimeType.startsWith("image/")) {
            val imageUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (imageUri != null) {
                viewModel.queuePendingShare(imageUri = imageUri, text = null)
            }
        } else if (mimeType == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.queuePendingShare(imageUri = null, text = sharedText)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!isUnlocked) {
            promptBiometricUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            isUnlocked = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_UNLOCKED, isUnlocked)
        super.onSaveInstanceState(outState)
    }

    private fun promptBiometricUnlock() {
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

        val canAuth = BiometricManager.from(this).canAuthenticate(authenticators)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            hasDeviceLockEnrolled = false
            lockNotice = "No screen lock or biometric enrolled. Enable a device PIN or fingerprint for privacy."
            return
        }

        hasDeviceLockEnrolled = true
        lockNotice = "Authenticate with biometrics or device PIN to access your triage vault."

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    isUnlocked = true
                    lockNotice = ""
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    lockNotice = "Locked: $errString"
                }
            },
        )

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock PocketTriage")
            .setSubtitle("Protected on-device triage")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            infoBuilder.setAllowedAuthenticators(authenticators)
        } else {
            @Suppress("DEPRECATION")
            infoBuilder.setDeviceCredentialAllowed(true)
        }

        prompt.authenticate(infoBuilder.build())
    }

    companion object {
        private const val KEY_UNLOCKED = "key_unlocked"
    }
}

@Composable
private fun LockedScreen(
    notice: String,
    hasDeviceLockEnrolled: Boolean,
    onUnlockClick: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onContinueWithoutLock: () -> Unit,
) {
    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(80.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Locked",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                "PocketTriage",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    "Encrypted Local Vault",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                notice.ifEmpty { "Authentication required to view encrypted triage logs." },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(28.dp))
            if (hasDeviceLockEnrolled) {
                Button(
                    onClick = onUnlockClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Unlock with Biometrics")
                }
            } else {
                Button(
                    onClick = onOpenSecuritySettings,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Open Device Security Settings")
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onContinueWithoutLock) {
                    Text("Continue (Unprotected Device)")
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                "AES-256 Keystore · Gemini Nano · Zero Network",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PocketTriageScreen(viewModel: TextTriageViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboardManager = LocalClipboardManager.current
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val smsFeatureEnabled = BuildConfig.ENABLE_SMS_ACCESS

    var hasSmsPermission by remember {
        mutableStateOf(smsFeatureEnabled && hasPermission(context, Manifest.permission.READ_SMS))
    }
    var hasContactsPermission by remember {
        mutableStateOf(smsFeatureEnabled && hasPermission(context, Manifest.permission.READ_CONTACTS))
    }
    var hasNotificationAccess by remember {
        mutableStateOf(isNotificationListenerEnabled(context))
    }
    var showSetupSheet by remember { mutableStateOf(false) }
    var showWipeConfirmDialog by remember { mutableStateOf(false) }

    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.triageImage(uri)
        }
    }

    val takePhotoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = pendingCaptureUri
        val file = pendingCaptureFile
        pendingCaptureUri = null
        pendingCaptureFile = null
        if (success && uri != null) {
            viewModel.triageImage(uri, tempCaptureFile = file)
        } else {
            file?.delete()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSmsPermission = smsFeatureEnabled && hasPermission(context, Manifest.permission.READ_SMS)
                hasContactsPermission = smsFeatureEnabled && hasPermission(context, Manifest.permission.READ_CONTACTS)
                hasNotificationAccess = isNotificationListenerEnabled(context)
                viewModel.refreshCachedSourceCounts(syncActive = hasNotificationAccess)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        hasSmsPermission = smsFeatureEnabled && (
            results[Manifest.permission.READ_SMS]
                ?: hasPermission(context, Manifest.permission.READ_SMS)
            )
        hasContactsPermission = smsFeatureEnabled && (
            results[Manifest.permission.READ_CONTACTS]
                ?: hasPermission(context, Manifest.permission.READ_CONTACTS)
            )

        if (hasSmsPermission) {
            viewModel.updateStatus("SMS/MMS access granted. Ready to scan.")
        } else {
            viewModel.updateStatus("READ_SMS denied. Screenshots & notification capture remain active.")
        }
    }

    val launchCameraCapture = {
        val capturesDir = File(context.cacheDir, "captures").apply { mkdirs() }
        val tempFile = File(capturesDir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile,
        )
        pendingCaptureFile = tempFile
        pendingCaptureUri = uri
        takePhotoLauncher.launch(uri)
    }

    val launchImagePicker = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val effectiveSmsPermission = smsFeatureEnabled && hasSmsPermission
    val hasAnyMessageSource = effectiveSmsPermission || hasNotificationAccess

    val activeSourceSummary = remember(effectiveSmsPermission, hasNotificationAccess, uiState.monitoredPackages) {
        buildList {
            if (effectiveSmsPermission) add("SMS")
            if (hasNotificationAccess) {
                for (app in MonitoredAppsCatalog.supportedApps) {
                    if (app.packageName in uiState.monitoredPackages) {
                        add(app.sourceTag)
                    }
                }
            }
        }.joinToString(" · ")
    }

    val filteredItems = remember(uiState.items, uiState.selectedTierFilter) {
        val targetTier = uiState.selectedTierFilter.tier
        if (targetTier == null) uiState.items else uiState.items.filter { it.tier == targetTier }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column {
                            Text(
                                "PocketTriage",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                "${uiState.rolePreset.label} · On-Device AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (uiState.strictComplianceMode) {
                        Surface(
                            onClick = { showSetupSheet = true },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Strict Mode On",
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    "Strict",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                        }
                    }
                    IconButton(onClick = {
                        viewModel.refreshCachedSourceCounts(syncActive = hasNotificationAccess)
                        showSetupSheet = true
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Sources & Compliance Settings",
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            if (uiState.isScanning) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.cancelScan() },
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(16.dp),
                    icon = { Icon(Icons.Rounded.Close, contentDescription = null) },
                    text = { Text("Stop Scan") },
                )
            } else {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (!hasAnyMessageSource) {
                            showSetupSheet = true
                            return@ExtendedFloatingActionButton
                        }
                        viewModel.startScan(
                            includeSmsMms = effectiveSmsPermission,
                            resolveContacts = smsFeatureEnabled && hasContactsPermission,
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    icon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                    text = { Text("Scan Messages") },
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 92.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "status_banner") {
                StatusTelemetryBanner(uiState = uiState)
            }

            item(key = "visual_triage_bar") {
                VisualTriageCard(
                    isScanning = uiState.isScanning,
                    onPickImage = launchImagePicker,
                    onTakePhoto = launchCameraCapture,
                )
            }

            item(key = "window_chips") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "SCAN WINDOW",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (activeSourceSummary.isNotEmpty()) {
                            Text(
                                text = activeSourceSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (window in ScanWindow.entries) {
                            val chipLabel = if (window == ScanWindow.SINCE_LAST && uiState.lastScanMillis > 0L) {
                                val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
                                "Since ${fmt.format(Date(uiState.lastScanMillis))}"
                            } else {
                                window.label
                            }
                            FilterChip(
                                selected = uiState.selectedWindow == window,
                                onClick = { viewModel.selectScanWindow(window) },
                                label = { Text(chipLabel) },
                            )
                        }
                    }
                }
            }

            if (!hasAnyMessageSource) {
                item(key = "onboarding_card") {
                    OnboardingCard(
                        smsFeatureEnabled = smsFeatureEnabled,
                        hasSmsPermission = effectiveSmsPermission,
                        hasNotificationAccess = hasNotificationAccess,
                        onGrantSms = {
                            permissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_SMS,
                                    Manifest.permission.READ_CONTACTS,
                                ),
                            )
                        },
                        onEnableNotifications = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                    )
                }
            } else if (uiState.items.isEmpty() && !uiState.isScanning) {
                item(key = "empty_state") {
                    EmptyStateCard(
                        activeSources = activeSourceSummary,
                        onOpenSetup = {
                            viewModel.refreshCachedSourceCounts(syncActive = hasNotificationAccess)
                            showSetupSheet = true
                        },
                    )
                }
            }

            if (uiState.items.isNotEmpty()) {
                item(key = "checklist_toolbar") {
                    ChecklistActionBar(
                        strictComplianceMode = uiState.strictComplianceMode,
                        items = uiState.items,
                        selectedTierFilter = uiState.selectedTierFilter,
                        onSelectTierFilter = viewModel::selectTierFilter,
                        onCopy = {
                            val markdown = MessageReader.formatItemsAsMarkdown(uiState.items)
                            clipboardManager.setText(AnnotatedString(markdown))
                            Toast.makeText(context, "Copied checklist", Toast.LENGTH_SHORT).show()
                        },
                        onShare = {
                            val markdown = MessageReader.formatItemsAsMarkdown(uiState.items)
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "PocketTriage Checklist")
                                putExtra(Intent.EXTRA_TEXT, markdown)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Triage"))
                        },
                        onExport = { viewModel.exportToDocuments() },
                        onClearCompleted = {
                            val removed = viewModel.clearCompletedItems()
                            if (removed.isNotEmpty()) {
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    val result = snackbarHostState.showSnackbar(
                                        message = "Cleared ${removed.size} completed item(s)",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.restoreItems(removed)
                                    }
                                }
                            }
                        },
                        onWipe = { showWipeConfirmDialog = true },
                        onOpenPolicy = {
                            viewModel.refreshCachedSourceCounts(syncActive = hasNotificationAccess)
                            showSetupSheet = true
                        },
                    )
                }

                if (filteredItems.isEmpty()) {
                    item(key = "filter_empty") {
                        Text(
                            text = "No ${uiState.selectedTierFilter.label} items in this checklist.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else {
                    items(
                        items = filteredItems,
                        key = { it.id },
                    ) { item ->
                        SwipeableTriageItemCard(
                            item = item,
                            modifier = Modifier.animateItem(),
                            onToggleDone = { viewModel.toggleItemDone(item.id) },
                            onAddToCalendar = { openCalendarEvent(context, item) },
                            onDismissed = {
                                val removed = viewModel.deleteItem(item.id)
                                if (removed != null) {
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val result = snackbarHostState.showSnackbar(
                                            message = "Removed \"${removed.sender}\"",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short,
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            viewModel.restoreItems(listOf(removed))
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }

            item(key = "disclaimer_footer") {
                Text(
                    text = "Triage aid only — not for clinical charting or replacing primary paging/EHR channels.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        }
    }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWipeConfirmDialog = false },
            icon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
            title = { Text("Wipe Encrypted Vault?") },
            text = {
                Text("This permanently deletes all triaged checklist items and cached notification messages from encrypted storage.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirmDialog = false
                        viewModel.clearAllLogs()
                    },
                ) {
                    Text("Wipe All", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showSetupSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSetupSheet = false },
        ) {
            SourcesAndPolicySheetContent(
                smsFeatureEnabled = smsFeatureEnabled,
                hasSmsPermission = effectiveSmsPermission,
                hasContactsPermission = smsFeatureEnabled && hasContactsPermission,
                hasNotificationAccess = hasNotificationAccess,
                monitoredPackages = uiState.monitoredPackages,
                cachedSourceCounts = uiState.cachedSourceCounts,
                strictComplianceMode = uiState.strictComplianceMode,
                retentionWindow = uiState.retentionWindow,
                rolePreset = uiState.rolePreset,
                onRequestSmsAndContacts = {
                    permissionsLauncher.launch(
                        arrayOf(
                            Manifest.permission.READ_SMS,
                            Manifest.permission.READ_CONTACTS,
                        ),
                    )
                },
                onRequestContactsOnly = {
                    permissionsLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                },
                onOpenNotificationSettings = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                },
                onSyncShade = {
                    viewModel.refreshCachedSourceCounts(syncActive = true)
                },
                onTogglePackage = viewModel::toggleMonitoredPackage,
                onToggleStrictMode = viewModel::setStrictComplianceMode,
                onSelectRetention = viewModel::selectRetentionWindow,
                onSelectRolePreset = viewModel::selectRolePreset,
            )
        }
    }
}

@Composable
private fun StatusTelemetryBanner(uiState: TextTriageUiState) {
    val dotColor = when {
        uiState.isScanning || uiState.downloadProgress != null -> MaterialTheme.colorScheme.primary
        uiState.modelReadiness == ModelReadiness.READY -> MaterialTheme.colorScheme.tertiary
        uiState.modelReadiness == ModelReadiness.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = uiState.statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }

            if (uiState.lastSourceBreakdown.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = "Sources: ${uiState.lastSourceBreakdown}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            val dlProgress = uiState.downloadProgress
            if (dlProgress != null) {
                LinearProgressIndicator(
                    progress = { dlProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    strokeCap = StrokeCap.Round,
                )
            } else if (uiState.isScanning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    strokeCap = StrokeCap.Round,
                )
            }

            if (uiState.streamingPreviewLine.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                ) {
                    Text(
                        text = "Analyzing: ${uiState.streamingPreviewLine}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VisualTriageCard(
    isScanning: Boolean,
    onPickImage: () -> Unit,
    onTakePhoto: () -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Visual Triage",
                    style = MaterialTheme.typography.titleMedium,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        "Zero Permissions",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
            Text(
                "Extract tasks, schedules, and deadlines from any screenshot, whiteboard, or paper notice offline.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    enabled = !isScanning,
                    onClick = onPickImage,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Screenshot")
                }
                OutlinedButton(
                    enabled = !isScanning,
                    onClick = onTakePhoto,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Take Photo")
                }
            }
        }
    }
}

@Composable
private fun OnboardingCard(
    smsFeatureEnabled: Boolean,
    hasSmsPermission: Boolean,
    hasNotificationAccess: Boolean,
    onGrantSms: () -> Unit,
    onEnableNotifications: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Connect Message & Email Sources",
                style = MaterialTheme.typography.titleMedium,
            )
            if (smsFeatureEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("1. SMS, MMS & Contacts", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Reads local inbox & resolves contact names",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (hasSmsPermission) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Granted",
                            tint = MaterialTheme.colorScheme.tertiary,
                        )
                    } else {
                        FilledTonalButton(
                            onClick = onGrantSms,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Allow")
                        }
                    }
                }
                HorizontalDivider()
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        if (smsFeatureEnabled) "2. Gmail, Outlook, RCS & Chat" else "Gmail, Outlook, RCS & Chat",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "Captures email & chat notifications securely offline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (hasNotificationAccess) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Enabled",
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                } else {
                    FilledTonalButton(
                        onClick = onEnableNotifications,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Enable")
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    activeSources: String,
    onOpenSetup: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                "Ready to Triage",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "Pick a screenshot above, share from any app, or tap Scan Messages for a prioritized URGENT / ACTION / FYI checklist.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (activeSources.isNotEmpty()) {
                Text(
                    "Monitoring: $activeSources",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
            }
            TextButton(onClick = onOpenSetup) {
                Text("Manage Sources & Compliance")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChecklistActionBar(
    strictComplianceMode: Boolean,
    items: List<TriageItem>,
    selectedTierFilter: TierFilter,
    onSelectTierFilter: (TierFilter) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onClearCompleted: () -> Unit,
    onWipe: () -> Unit,
    onOpenPolicy: () -> Unit,
) {
    val itemCount = items.size
    val doneCount = items.count { it.isDone }
    val urgentOpenCount = items.count { !it.isDone && it.tier == UrgencyTier.URGENT }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Action Checklist",
                    style = MaterialTheme.typography.titleMedium,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = "$doneCount/$itemCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (urgentOpenCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(
                            text = "$urgentOpenCount Urgent",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (doneCount > 0) {
                    TextButton(
                        onClick = onClearCompleted,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("Clear Done")
                    }
                }
                TextButton(
                    onClick = onWipe,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Wipe")
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (filter in TierFilter.entries) {
                val count = if (filter.tier == null) {
                    items.size
                } else {
                    items.count { it.tier == filter.tier }
                }
                FilterChip(
                    selected = selectedTierFilter == filter,
                    onClick = { onSelectTierFilter(filter) },
                    label = { Text("${filter.label} ($count)") },
                )
            }
        }

        if (strictComplianceMode) {
            AssistChip(
                onClick = onOpenPolicy,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text("Strict Mode: Copy, Share & Export locked") },
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = onCopy,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Copy")
                }
                OutlinedButton(
                    onClick = onShare,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = onExport,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Export .md")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesAndPolicySheetContent(
    smsFeatureEnabled: Boolean,
    hasSmsPermission: Boolean,
    hasContactsPermission: Boolean,
    hasNotificationAccess: Boolean,
    monitoredPackages: Set<String>,
    cachedSourceCounts: Map<String, Int>,
    strictComplianceMode: Boolean,
    retentionWindow: RetentionWindow,
    rolePreset: TriageRolePreset,
    onRequestSmsAndContacts: () -> Unit,
    onRequestContactsOnly: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSyncShade: () -> Unit,
    onTogglePackage: (String) -> Unit,
    onToggleStrictMode: (Boolean) -> Unit,
    onSelectRetention: (RetentionWindow) -> Unit,
    onSelectRolePreset: (TriageRolePreset) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Sources & Compliance", style = MaterialTheme.typography.titleLarge)

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Strict Compliance Mode", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "Blocks Copy, Share & Documents export so triaged notes stay inside AES-256 encrypted storage.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = strictComplianceMode,
                    onCheckedChange = onToggleStrictMode,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Triage Role Preset", style = MaterialTheme.typography.titleSmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (preset in TriageRolePreset.entries) {
                    FilterChip(
                        selected = rolePreset == preset,
                        onClick = { onSelectRolePreset(preset) },
                        label = { Text(preset.label) },
                    )
                }
            }
            Text(
                rolePreset.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Encrypted Auto-Purge Retention", style = MaterialTheme.typography.titleSmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (window in RetentionWindow.entries) {
                    FilterChip(
                        selected = retentionWindow == window,
                        onClick = { onSelectRetention(window) },
                        label = { Text(window.label) },
                    )
                }
            }
            Text(
                "Cached messages and checklist items older than ${retentionWindow.label} are purged automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider()

        Text("Permissions", style = MaterialTheme.typography.titleSmall)

        if (smsFeatureEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("SMS, MMS & Contacts", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        if (hasSmsPermission && hasContactsPermission) {
                            "Local inbox & contact lookup active"
                        } else if (hasSmsPermission) {
                            "SMS active (grant Contacts for sender names)"
                        } else {
                            "Not granted"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!hasSmsPermission) {
                    FilledTonalButton(onClick = onRequestSmsAndContacts) {
                        Text("Allow")
                    }
                } else if (!hasContactsPermission) {
                    OutlinedButton(onClick = onRequestContactsOnly) {
                        Text("Contacts")
                    }
                } else {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Active",
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Notification Listener", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (hasNotificationAccess) {
                        "Active — capturing incoming & shade alerts"
                    } else {
                        "Required for Gmail, Outlook, RCS, Teams, WhatsApp & Slack"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!hasNotificationAccess) {
                FilledTonalButton(onClick = onOpenNotificationSettings) {
                    Text("Enable")
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active",
                    tint = MaterialTheme.colorScheme.tertiary,
                )
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Monitored Apps (${retentionWindow.label} Cache)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Toggle which apps are captured on-device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hasNotificationAccess) {
                TextButton(onClick = onSyncShade) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sync")
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (app in MonitoredAppsCatalog.supportedApps) {
                val isSelected = app.packageName in monitoredPackages
                val count = cachedSourceCounts[app.sourceTag] ?: 0
                val icon = if (app.sourceTag == "Gmail" || app.sourceTag == "Outlook") {
                    Icons.Rounded.Email
                } else {
                    Icons.Rounded.Notifications
                }
                Surface(
                    onClick = { onTogglePackage(app.packageName) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    app.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    if (isSelected) {
                                        "$count notification(s) captured (${retentionWindow.label})"
                                    } else {
                                        "Paused"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Enabled",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).padding(top = 1.dp),
                )
                Text(
                    "Gmail & Outlook are read from active and incoming notifications (Android does not expose historical email databases offline). If corporate MDM hides Outlook previews, share an email or screenshot directly to PocketTriage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableTriageItemCard(
    item: TriageItem,
    modifier: Modifier = Modifier,
    onToggleDone: () -> Unit,
    onAddToCalendar: () -> Unit,
    onDismissed: () -> Unit,
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd || value == SwipeToDismissBoxValue.EndToStart) {
                onDismissed()
                true
            } else {
                false
            }
        },
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val alignment = if (dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                Alignment.CenterStart
            } else {
                Alignment.CenterEnd
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = alignment,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "Remove item",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
    ) {
        TriageItemCard(
            item = item,
            onToggleDone = onToggleDone,
            onAddToCalendar = onAddToCalendar,
        )
    }
}

@Composable
private fun TriageItemCard(
    item: TriageItem,
    modifier: Modifier = Modifier,
    onToggleDone: () -> Unit,
    onAddToCalendar: () -> Unit,
) {
    val accentColor = when {
        item.isDone -> MaterialTheme.colorScheme.outlineVariant
        item.tier == UrgencyTier.URGENT -> MaterialTheme.colorScheme.error
        item.tier == UrgencyTier.ACTION -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val badgeBgColor = when {
        item.isDone -> MaterialTheme.colorScheme.surfaceContainerHigh
        item.tier == UrgencyTier.URGENT -> MaterialTheme.colorScheme.errorContainer
        item.tier == UrgencyTier.ACTION -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeTextColor = when {
        item.isDone -> MaterialTheme.colorScheme.onSurfaceVariant
        item.tier == UrgencyTier.URGENT -> MaterialTheme.colorScheme.onErrorContainer
        item.tier == UrgencyTier.ACTION -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    OutlinedCard(
        onClick = onToggleDone,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (item.isDone) {
                MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            },
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (!item.isDone && item.tier == UrgencyTier.URGENT) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Checkbox(
                    checked = item.isDone,
                    onCheckedChange = null,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeBgColor,
                        ) {
                            Text(
                                text = item.tier.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeTextColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = item.sender,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (item.isDone) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            textDecoration = if (item.isDone) TextDecoration.LineThrough else TextDecoration.None,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = item.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (item.isDone) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        textDecoration = if (item.isDone) TextDecoration.LineThrough else TextDecoration.None,
                    )
                    if (item.timeHint.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Text(
                                    text = item.timeHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            TextButton(
                                onClick = onAddToCalendar,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DateRange,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add to Cal")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openCalendarEvent(context: Context, item: TriageItem) {
    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, "${item.sender}: ${item.summary}")
        putExtra(CalendarContract.Events.DESCRIPTION, "Extracted detail: ${item.timeHint}")
    }
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, "No calendar app found", Toast.LENGTH_SHORT).show()
        }
}

private fun hasPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun isNotificationListenerEnabled(context: Context): Boolean {
    return NotificationManagerCompat
        .getEnabledListenerPackages(context)
        .contains(context.packageName)
}
