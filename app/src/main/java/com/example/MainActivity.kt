package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.core.authStateFlow
import com.example.core.configureAppCheck
import com.example.data.ai.SmartBillAiService
import com.example.data.model.ParsedBillDraft
import com.example.data.model.RecordStatus
import com.example.data.model.UiState
import com.example.data.repository.QuickBillRepository
import com.example.ui.screens.AiScanScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BillDetailScreen
import com.example.ui.screens.BillEditorScreen
import com.example.ui.screens.BusinessSettingsScreen
import com.example.ui.screens.LedgerHomeScreen
import com.example.ui.theme.QuickBillTheme
import com.example.ui.viewmodel.QuickBillViewModel
import com.example.util.WhatsAppShareHelper
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private const val ROUTE_LEDGER = "ledger"
private const val ROUTE_SCAN = "scan"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_EDITOR = "editor"
private const val ROUTE_DETAIL = "detail"

private data class TopTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_TABS = listOf(
    TopTab(ROUTE_LEDGER, R.string.tab_ledger, Icons.Rounded.ReceiptLong, Icons.Outlined.ReceiptLong, "nav_ledger"),
    TopTab(ROUTE_SCAN, R.string.tab_scan, Icons.Rounded.DocumentScanner, Icons.Outlined.DocumentScanner, "nav_scan"),
    TopTab(ROUTE_SETTINGS, R.string.tab_settings, Icons.Rounded.Storefront, Icons.Outlined.Storefront, "nav_settings")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent BEFORE Compose UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            QuickBillTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedQuickBillShell(currentUserId = user.uid)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedQuickBillShell(currentUserId: String) {
    val context = LocalContext.current
    val viewModel: QuickBillViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                QuickBillViewModel(
                    repository = QuickBillRepository(db),
                    aiService = SmartBillAiService(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val recordsState by viewModel.recordsState.collectAsStateWithLifecycle()
    val profile by viewModel.profileState.collectAsStateWithLifecycle()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()
    val textParseState by viewModel.textParseState.collectAsStateWithLifecycle()
    val messageComposeState by viewModel.messageComposeState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val feedbackMessage by viewModel.feedbackMessage.collectAsStateWithLifecycle()

    var pendingDraftForEditor by remember { mutableStateOf<ParsedBillDraft?>(null) }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_LEDGER

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(feedbackMessage) {
        val msg = feedbackMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    val isTopLevelTab = currentRoute == ROUTE_LEDGER || currentRoute == ROUTE_SCAN || currentRoute == ROUTE_SETTINGS

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                if (isTopLevelTab) {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                fontWeight = FontWeight.Bold
                            )
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                }
            },
            bottomBar = {
                if (isTopLevelTab && !useNavRail) {
                    NavigationBar {
                        TOP_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(ROUTE_LEDGER) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentRoute == ROUTE_LEDGER) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            pendingDraftForEditor = null
                            navController.navigate(ROUTE_EDITOR)
                        },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text(stringResource(R.string.tab_create)) },
                        modifier = Modifier.testTag("fab_new_bill")
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isTopLevelTab && useNavRail) {
                    NavigationRail(
                        header = {
                            FloatingActionButton(
                                onClick = {
                                    pendingDraftForEditor = null
                                    navController.navigate(ROUTE_EDITOR)
                                },
                                modifier = Modifier.testTag("rail_new_bill")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.tab_create))
                            }
                        }
                    ) {
                        TOP_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(ROUTE_LEDGER) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_LEDGER
                    ) {
                        composable(ROUTE_LEDGER) {
                            LedgerHomeScreen(
                                recordsState = recordsState,
                                profile = profile,
                                onOpenRecord = { id ->
                                    viewModel.resetMessageComposeState()
                                    navController.navigate("$ROUTE_DETAIL/$id")
                                },
                                onCreateBill = {
                                    pendingDraftForEditor = null
                                    navController.navigate(ROUTE_EDITOR)
                                },
                                onOpenScanner = {
                                    navController.navigate(ROUTE_SCAN) {
                                        popUpTo(ROUTE_LEDGER) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onQuickWhatsApp = { record ->
                                    val msg = record.whatsappMessage.ifBlank {
                                        WhatsAppShareHelper.formatDefaultWhatsappMessage(
                                            record = record,
                                            businessName = profile.businessName,
                                            paymentNote = profile.paymentNote
                                        )
                                    }
                                    if (record.parsedStatus == RecordStatus.PENDING) {
                                        viewModel.saveWhatsappMessageAndMarkSent(record.id, msg, markSent = true)
                                    }
                                    WhatsAppShareHelper.openWhatsAppChat(
                                        context = context,
                                        phone = record.partyPhone,
                                        message = msg
                                    )
                                },
                                onMarkPaid = { record ->
                                    viewModel.updateStatus(record.id, RecordStatus.PAID)
                                }
                            )
                        }

                        composable(ROUTE_SCAN) {
                            AiScanScreen(
                                scanState = scanState,
                                isSaving = isSaving,
                                onScanBitmap = { bmp -> viewModel.scanReceiptBitmap(bmp) },
                                onResetScan = { viewModel.resetScanState() },
                                onSaveScannedRecord = { record ->
                                    viewModel.saveRecord(record) { newId ->
                                        viewModel.resetScanState()
                                        navController.navigate("$ROUTE_DETAIL/$newId")
                                    }
                                },
                                onEditDraftInEditor = { draft ->
                                    pendingDraftForEditor = draft
                                    navController.navigate(ROUTE_EDITOR)
                                }
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            BusinessSettingsScreen(
                                profile = profile,
                                isSaving = isSaving,
                                onSaveProfile = { name, currency, note, tax ->
                                    viewModel.saveBusinessProfile(name, currency, note, tax)
                                }
                            )
                        }

                        composable(
                            route = "$ROUTE_EDITOR?recordId={recordId}",
                            arguments = listOf(
                                navArgument("recordId") {
                                    type = NavType.StringType
                                    nullable = true
                                    defaultValue = null
                                }
                            )
                        ) { entry ->
                            val recordId = entry.arguments?.getString("recordId")
                            val allRecords = (recordsState as? UiState.Success)?.data ?: emptyList()
                            val existing = recordId?.let { id -> allRecords.firstOrNull { it.id == id } }

                            BillEditorScreen(
                                existingRecord = existing,
                                initialDraft = if (existing == null) pendingDraftForEditor else null,
                                profile = profile,
                                textParseState = textParseState,
                                isSaving = isSaving,
                                onParseOrderText = { raw -> viewModel.parseOrderText(raw) },
                                onResetTextParse = { viewModel.resetTextParseState() },
                                onSave = { record ->
                                    viewModel.saveRecord(record) { savedId ->
                                        pendingDraftForEditor = null
                                        viewModel.resetMessageComposeState()
                                        navController.navigate("$ROUTE_DETAIL/$savedId") {
                                            popUpTo(ROUTE_LEDGER)
                                        }
                                    }
                                },
                                onBack = {
                                    pendingDraftForEditor = null
                                    navController.popBackStack()
                                }
                            )
                        }

                        composable(
                            route = "$ROUTE_DETAIL/{recordId}",
                            arguments = listOf(
                                navArgument("recordId") {
                                    type = NavType.StringType
                                }
                            )
                        ) { entry ->
                            val recordId = entry.arguments?.getString("recordId") ?: ""
                            val allRecords = (recordsState as? UiState.Success)?.data ?: emptyList()
                            val record = allRecords.firstOrNull { it.id == recordId }

                            BillDetailScreen(
                                record = record,
                                profile = profile,
                                messageComposeState = messageComposeState,
                                onBack = { navController.popBackStack() },
                                onEdit = {
                                    pendingDraftForEditor = null
                                    navController.navigate("$ROUTE_EDITOR?recordId=$recordId")
                                },
                                onDelete = {
                                    viewModel.deleteRecord(recordId) {
                                        navController.popBackStack()
                                    }
                                },
                                onStatusChange = { status ->
                                    viewModel.updateStatus(recordId, status)
                                },
                                onPolishMessageWithAi = { rec, tone ->
                                    viewModel.composeAiWhatsappMessage(rec, tone)
                                },
                                onSaveMessageAndMarkSent = { msg, markSent ->
                                    viewModel.saveWhatsappMessageAndMarkSent(recordId, msg, markSent)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
