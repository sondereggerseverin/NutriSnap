package ch.nutrisnap.app


import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import ch.nutrisnap.app.data.model.MealType
import ch.nutrisnap.app.domain.SharedContent
import ch.nutrisnap.app.health.HealthConnectManager
import ch.nutrisnap.app.service.NotificationHelper
import ch.nutrisnap.app.service.NotificationScheduler
import ch.nutrisnap.app.ui.components.OfflineBanner
import ch.nutrisnap.app.ui.components.SyncStatusBanner
import ch.nutrisnap.app.ui.screens.HealthConnectScreen
import ch.nutrisnap.app.ui.screens.analysis.AnalysisScreen
import ch.nutrisnap.app.ui.screens.auth.AuthViewModel
import ch.nutrisnap.app.ui.screens.auth.LoginScreen
import ch.nutrisnap.app.ui.screens.customfood.CreateCustomFoodScreen
import ch.nutrisnap.app.ui.screens.customfood.CustomFoodListScreen
import ch.nutrisnap.app.ui.screens.ingredientdefaults.IngredientDefaultsScreen
import ch.nutrisnap.app.ui.screens.nutrient.NutrientDetailScreen
import ch.nutrisnap.app.ui.screens.diary.DiaryScreen
import ch.nutrisnap.app.ui.screens.export.ExportScreen
import ch.nutrisnap.app.ui.screens.chat.DataChatScreen
import ch.nutrisnap.app.ui.screens.home.HomeScreen
import ch.nutrisnap.app.ui.screens.mealtemplate.MealTemplateScreen
import ch.nutrisnap.app.ui.screens.recipes.RecipesHubScreen
import ch.nutrisnap.app.ui.screens.scan.FoodScanScreen
import ch.nutrisnap.app.ui.screens.scan.NutritionLabelScanScreen
import ch.nutrisnap.app.ui.screens.scan.ScanChooserScreen
import ch.nutrisnap.app.ui.screens.security.BiometricLockScreen
import ch.nutrisnap.app.ui.screens.settings.CrashLogScreen
import ch.nutrisnap.app.ui.screens.settings.KEY_BIOMETRIC_LOCK
import ch.nutrisnap.app.ui.screens.settings.NotificationSettingsScreen
import ch.nutrisnap.app.ui.screens.settings.MealOrderScreen
import ch.nutrisnap.app.ui.screens.settings.SettingsScreen
import ch.nutrisnap.app.ui.screens.settings.YazioImportScreen
import ch.nutrisnap.app.ui.screens.settings.notifDataStore
import ch.nutrisnap.app.ui.theme.NutriSnapTheme
import ch.nutrisnap.app.ui.viewmodel.HealthConnectViewModel
import ch.nutrisnap.app.utils.NetworkMonitor
import kotlinx.coroutines.flow.map
import ch.nutrisnap.app.ui.theme.NutriFont
import ch.nutrisnap.app.ui.theme.NutriRadius

sealed class Screen(val route: String, val label: String, val icon: ImageVector) {
    object Home      : Screen("home",       "Start",    Icons.Default.Home)
    object Diary     : Screen("diary",      "Tagebuch", Icons.Default.MenuBook)
    object Coach     : Screen("coach",      "Coach",    Icons.Default.AutoAwesome)
    object Recipes   : Screen("recipes",    "Rezepte",  Icons.Default.RestaurantMenu)
    object Analysis  : Screen("analysis",   "Auswertung",  Icons.Default.BarChart)
    object Settings  : Screen("settings",   "Mehr",     Icons.Default.Settings)
}

// 5 Tabs (Material-Empfehlung). Auswertung bleibt als Stack-Screen unter «Mehr» erreichbar.
// KI-Koch weiter als zweiter Tab in RecipesHubScreen.
val bottomNavItems = listOf(
    Screen.Home, Screen.Diary, Screen.Recipes, Screen.Coach, Screen.Settings
)

/** So lange darf die App im Hintergrund sein, bevor sie sich wieder sperrt. */
private const val RELOCK_AFTER_MS = 60_000L

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    /** Compose-State, damit auch ein Teilen in die bereits offene App ankommt. */
    private var shared by mutableStateOf(SharedContent.EMPTY)

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) NotificationScheduler.applyFromPrefs(this) }

    private val healthConnectPermLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        // Verbunden = Lesen ok; WRITE_NUTRITION ist optional und darf den Callback nicht blockieren.
        if (granted.containsAll(HealthConnectManager.REQUIRED_PERMISSIONS)) {
            healthConnectViewModel?.onPermissionGranted()
        }
    }

    private var healthConnectViewModel: HealthConnectViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Nur beim echten Start auswerten: nach Drehen oder aus «Letzte Apps» liefert Android
        // denselben Intent erneut, und der alte Link würde noch einmal importiert.
        val fromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) shared = readShared(intent)
        NotificationHelper.createChannels(this)
        // Nur fragen, wenn die Erlaubnis wirklich noch fehlt – vorher lief der Dialog
        // bei jedem Kaltstart los.
        val notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (notifGranted) NotificationScheduler.applyFromPrefs(this)
        else notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            NutriSnapTheme {
                val authVm: AuthViewModel = viewModel()
                val isLoggedIn by authVm.isLoggedIn.collectAsStateWithLifecycle()

                when (isLoggedIn) {
                    null  -> Box(modifier = Modifier.fillMaxSize())
                    false -> LoginScreen()
                    true  -> {
                        // Pull remote (web-created) rows on first composition AND every time
                        // the app comes back to the foreground. Previously this only ran once
                        // per login (LaunchedEffect(Unit)), so entries added on the web app
                        // never showed up on the phone unless you logged out/in again.
                        val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
                        DisposableEffect(lifecycleOwner) {
                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                    ch.nutrisnap.app.data.supabase.SyncManager.requestSync(this@MainActivity)
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }
                        val networkMonitor = remember { NetworkMonitor(this) }
                        val isOnline by networkMonitor.isOnline.collectAsStateWithLifecycle(initialValue = true)
                        // Zurück im Netz, während die App offen ist: gleich nachholen.
                        LaunchedEffect(isOnline) {
                            if (isOnline) ch.nutrisnap.app.data.supabase.SyncManager.requestSync(this@MainActivity)
                        }
                        val biometricEnabled by remember {
                            notifDataStore.data
                                .map<androidx.datastore.preferences.core.Preferences, Boolean?> { it[KEY_BIOMETRIC_LOCK] ?: false }
                        }.collectAsStateWithLifecycle(initialValue = null)
                        // null = Einstellung noch nicht gelesen: nichts zeigen, statt kurz ungesperrt aufzublitzen.
                        var isUnlocked by remember { mutableStateOf<Boolean?>(null) }
                        val screenState = rememberSaveableStateHolder()

                        val hcVm: HealthConnectViewModel = viewModel()
                        LaunchedEffect(Unit) { healthConnectViewModel = hcVm }
                        LaunchedEffect(biometricEnabled) {
                            val enabled = biometricEnabled ?: return@LaunchedEffect
                            if (isUnlocked == null || !enabled) isUnlocked = !enabled
                        }
                        // Nach längerer Zeit im Hintergrund erneut sperren. Die Frist lässt kurze
                        // Ausflüge zu (Kamera, Dateiauswahl, PIN-Abfrage).
                        DisposableEffect(lifecycleOwner, biometricEnabled) {
                            var leftAt = 0L
                            val lockObserver = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                when (event) {
                                    androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                                        leftAt = android.os.SystemClock.elapsedRealtime()
                                    androidx.lifecycle.Lifecycle.Event.ON_START ->
                                        if (biometricEnabled == true && leftAt > 0L &&
                                            android.os.SystemClock.elapsedRealtime() - leftAt > RELOCK_AFTER_MS
                                        ) isUnlocked = false
                                    else -> Unit
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(lockObserver)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(lockObserver) }
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                OfflineBanner(isOnline = isOnline)
                                // Der Balken steht schon unter der Statusleiste, der Inhalt soll den
                                // Abstand dann nicht ein zweites Mal einrechnen.
                                Box(
                                    if (isOnline) Modifier.fillMaxSize()
                                    else Modifier.fillMaxSize().consumeWindowInsets(WindowInsets.statusBars)
                                ) {
                                if (isUnlocked == null) {
                                    Box(Modifier.fillMaxSize())
                                } else if (isUnlocked == false) {
                                    BiometricLockScreen(onUnlocked = { isUnlocked = true })
                                } else {
                                    // Navigation überlebt das Sperren.
                                    screenState.SaveableStateProvider("main") {
                                    MainScaffold(
                                        shared = shared,
                                        onSharedConsumed = { shared = SharedContent.EMPTY },
                                        hcVm = hcVm,
                                        onLogout = { authVm.onLoggedOut() },
                                        onRequestHealthPermission = {
                                            healthConnectPermLauncher.launch(
                                                HealthConnectManager.REQUESTABLE_PERMISSIONS
                                            )
                                        }
                                    )
                                    }
                                }
                                }
                            }
                            // Overlay: nimmt keinen Layout-Platz, schwebt über dem Content
                            if (isOnline) SyncStatusBanner()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = readShared(intent)
        if (incoming != SharedContent.EMPTY) shared = incoming
    }

    private fun readShared(intent: Intent?): SharedContent {
        if (intent == null) return SharedContent.EMPTY
        if (intent.action == Intent.ACTION_VIEW) return SharedContent.fromViewLink(intent.dataString)
        extractSharedRecipeJson(intent)?.let { return SharedContent(recipeJson = it) }
        val content = SharedContent.fromUrls(extractSharedUrls(intent))
        val isShare = intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE
        if (isShare && !content.isRecipeShare) {
            android.widget.Toast.makeText(
                this, "Kein Link oder NutriSnap-Rezept im geteilten Inhalt gefunden", android.widget.Toast.LENGTH_LONG
            ).show()
        }
        return content
    }

    /**
     * Erkennt ein von Claude (Chat) geteiltes Rezept-JSON (Text markieren -> Teilen, oder
     * Teilen einer heruntergeladenen .json-Datei). Gibt null zurueck fuer alles andere
     * (z.B. normale Insta/TikTok/Web-Links), damit die bestehende Link-Erkennung unveraendert
     * weiterlaeuft.
     */
    private fun extractSharedRecipeJson(intent: Intent?): String? {
        if (intent == null) return null
        val text = when {
            intent.action == Intent.ACTION_SEND && intent.type == "text/plain" ->
                intent.getStringExtra(Intent.EXTRA_TEXT)
            intent.action == Intent.ACTION_SEND && intent.type == "application/json" -> {
                val uri = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
                uri?.let { u -> runCatching {
                    contentResolver.openInputStream(u)?.use { it.reader().readText() }
                }.getOrNull() }
            }
            else -> null
        } ?: return null
        return text.takeIf { ch.nutrisnap.app.domain.RecipeJsonImport.tryParse(it) != null }
    }

    /**
     * Erkennt einen oder mehrere geteilte Links.
     * - ACTION_SEND (text/plain): extrahiert ALLE URLs aus dem Text, nicht nur eine am Anfang —
     *   deckt den Fall ab, dass mehrere Insta/TikTok-Links in einer Notiz zusammen geteilt werden.
     * - ACTION_SEND_MULTIPLE (text/plain): manche Apps hängen mehrere Texte als
     *   EXTRA_TEXT-ArrayList an; falls nicht vorhanden, wird der einzelne EXTRA_TEXT genutzt.
     */
    private fun extractSharedUrls(intent: Intent?): List<String> {
        if (intent == null) return emptyList()
        return when {
            intent.action == Intent.ACTION_SEND && intent.type == "text/plain" ->
                ch.nutrisnap.app.domain.UrlExtractor.extractAll(intent.getStringExtra(Intent.EXTRA_TEXT) ?: "")
            intent.action == Intent.ACTION_SEND_MULTIPLE && intent.type == "text/plain" -> {
                val texts = intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)
                    ?.joinToString("\n") { it.toString() }
                    ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
                ch.nutrisnap.app.domain.UrlExtractor.extractAll(texts)
            }
            else -> emptyList()
        }
    }
}

// ── Navigations-Transitions ────────────────────────────────────────────────────
// Tabs (Bottom-Nav): sanftes Ueberblenden statt hartem Schnitt.
// Gestapelte Screens (Settings-Unterseiten etc.): seitliches Hinein-/Hinausschieben,
// vermittelt Vorwaerts-/Zurueck-Navigation analog zur System-Navigation.
private val tabEnter = fadeIn(tween(220))
private val tabExit  = fadeOut(tween(180))
private val pushEnter = slideInHorizontally(tween(280)) { it / 4 } + fadeIn(tween(280))
private val pushExit  = slideOutHorizontally(tween(280)) { -it / 4 } + fadeOut(tween(200))
private val popEnter  = slideInHorizontally(tween(280)) { -it / 4 } + fadeIn(tween(280))
private val popExit   = slideOutHorizontally(tween(280)) { it / 4 } + fadeOut(tween(200))

@Composable
fun MainScaffold(
    shared: SharedContent,
    onSharedConsumed: () -> Unit,
    hcVm: HealthConnectViewModel,
    onRequestHealthPermission: () -> Unit,
    onLogout: () -> Unit = {}
) {
    val navController = rememberNavController()
    val backEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backEntry?.destination?.route

    LaunchedEffect(shared) {
        when {
            shared.openQuickAdd -> {
                navController.navigate(shared.meal?.let { "diary?meal=${it.name}&open=true" } ?: "diary?open=true") {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                }
                onSharedConsumed()
            }
            // Rezepte: verbraucht wird der Inhalt erst im RecipesScreen.
            shared.isRecipeShare && currentRoute?.startsWith(Screen.Recipes.route) != true ->
                navController.navigate(Screen.Recipes.route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true; restoreState = true
                }
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current

    Scaffold(bottomBar = {
        // MeinHealth-Look: flache Leiste in Kartenfarbe über die volle Breite,
        // aktiver Tab mit Akzent-Pille.
        Box(
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(elevation = 8.dp, clip = false),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                NavigationBar(
                    containerColor = Color.Transparent,
                    tonalElevation = 0.dp,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .height(68.dp)
                ) {
                    bottomNavItems.forEach { screen ->
                        val label = screen.label
                        NavigationBarItem(
                            selected = currentRoute == screen.route ||
                                currentRoute?.startsWith("${screen.route}?") == true,
                            onClick = {
                                navController.navigate(screen.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true; restoreState = true
                                }
                            },
                            icon = { Icon(screen.icon, contentDescription = label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            label = {
                                Text(
                                    label,
                                    maxLines = 1,
                                    fontSize = NutriFont.Caption,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }
        }
    }) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            // Statusleiste und Navigationsleiste sind damit erledigt. Ohne «consume» rechnete jeder
            // Bildschirm sie nochmals ein, und die Tastatur verdeckte Felder am unteren Rand.
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
        ) {
            composable(
                Screen.Home.route,
                enterTransition = { tabEnter }, exitTransition = { tabExit },
                popEnterTransition = { tabEnter }, popExitTransition = { tabExit }
            ) {
                HomeScreen(
                    hcVm = hcVm,
                    onNavigateToDiary = { meal, autoOpenAdd ->
                        // open=true: restoreState aus, sonst bleibt das Add-Sheet zu
                        // (alte Compose-Instanz mit showAddSheet=false).
                        val route = if (meal != null) "diary?meal=${meal.name}&open=$autoOpenAdd"
                                    else "diary?open=$autoOpenAdd"
                        navController.navigate(route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = !autoOpenAdd
                        }
                    },
                    onNavigateToHealth = { navController.navigate("health") },
                    onNavigateToFoodScan = { navController.navigate("food_scan") },
                    onNavigateToBarcode = { navController.navigate("diary?open=true&scan=true") },
                    onNavigateToLabelScan = { navController.navigate("nutrition_label_scan") },
                    onNavigateToCustomFoods = { navController.navigate("custom_foods") },
                    onNavigateToMealTemplates = { navController.navigate("meal_templates") },
                    onNavigateToNutrientDetail = { key ->
                        navController.navigate("nutrient_detail/$key")
                    },
                    onNavigateToCookSuggestions = {
                        navController.navigate("recipes?cook=true") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = false
                        }
                    },
                    onNavigateToAnalysis = {
                        navController.navigate(Screen.Analysis.route)
                    }
                )
            }
            composable(
                route = "diary?meal={meal}&open={open}&scan={scan}",
                arguments = listOf(
                    navArgument("meal") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("open") { type = NavType.BoolType; defaultValue = false },
                    navArgument("scan") { type = NavType.BoolType; defaultValue = false }
                ),
                enterTransition = { tabEnter }, exitTransition = { tabExit },
                popEnterTransition = { tabEnter }, popExitTransition = { tabExit }
            ) { backStackEntry ->
                val mealArg = backStackEntry.arguments?.getString("meal")?.let { runCatching { MealType.valueOf(it) }.getOrNull() }
                val openArg = backStackEntry.arguments?.getBoolean("open") ?: false
                val scanArg = backStackEntry.arguments?.getBoolean("scan") ?: false
                DiaryScreen(
                    initialMeal = mealArg,
                    autoOpenAdd = openArg,
                    autoOpenScanner = scanArg,
                    onNavigateToLabelScan = { barcode ->
                        navController.navigate("nutrition_label_scan?barcode=$barcode")
                    },
                    onNavigateToManualProduct = { barcode ->
                        navController.navigate("custom_food_create?barcode=$barcode")
                    },
                    onNavigateToPhotoScan = { meal ->
                        val route = if (meal != null) "food_scan?meal=${meal.name}" else "food_scan"
                        navController.navigate(route)
                    }
                )
            }
            composable(
                route = "recipes?cook={cook}",
                arguments = listOf(
                    navArgument("cook") { type = NavType.BoolType; defaultValue = false }
                ),
                enterTransition = { tabEnter }, exitTransition = { tabExit },
                popEnterTransition = { tabEnter }, popExitTransition = { tabExit }
            ) { backStackEntry ->
                val openCook = backStackEntry.arguments?.getBoolean("cook") ?: false
                RecipesHubScreen(
                    shared = shared,
                    onSharedConsumed = onSharedConsumed,
                    openCookSheet = openCook
                )
            }
            composable(
                Screen.Coach.route,
                enterTransition = { tabEnter }, exitTransition = { tabExit },
                popEnterTransition = { tabEnter }, popExitTransition = { tabExit }
            ) {
                DataChatScreen(onBack = null)
            }
            composable(
                Screen.Analysis.route,
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                AnalysisScreen(onBack = { navController.popBackStack() })
            }
            composable(
                Screen.Settings.route,
                enterTransition = { tabEnter }, exitTransition = { tabExit },
                popEnterTransition = { tabEnter }, popExitTransition = { tabExit }
            ) {
                SettingsScreen(
                    onNavigateToNotifSettings = { navController.navigate("notif_settings") },
                    onNavigateToAnalysis      = { navController.navigate(Screen.Analysis.route) },
                    onNavigateToExport        = { navController.navigate("export") },
                    onNavigateToCustomFoods   = { navController.navigate("custom_foods") },
                    onNavigateToIngredientDefaults = { navController.navigate("ingredient_defaults") },
                    onNavigateToMealTemplates = { navController.navigate("meal_templates") },
                    onNavigateToYazioImport   = { navController.navigate("yazio_import") },
                    onNavigateToScan          = { navController.navigate("scan_chooser") },
                    onNavigateToMealOrder     = { navController.navigate("meal_order") },
                    onNavigateToShoppingList  = { navController.navigate("shopping_list") },
                    onNavigateToSupplements   = { navController.navigate("supplements") },
                    onNavigateToCrashLog      = { navController.navigate("crash_log") },
                    onNavigateToWeightLog     = { navController.navigate("weight_log") },
                    onLogout                  = onLogout
                )
            }
            composable(
                "meal_order",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                MealOrderScreen(onBack = { navController.popBackStack() })
            }
            composable(
                "scan_chooser",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                ScanChooserScreen(
                    onBarcode       = { navController.navigate("diary?open=true&scan=true") },
                    onPhotoEstimate = { navController.navigate("food_scan") },
                    onLabelPhoto    = { navController.navigate("nutrition_label_scan") },
                    onBack          = { navController.popBackStack() }
                )
            }
            composable(
                "export",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                ExportScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = "nutrient_detail/{key}",
                arguments = listOf(navArgument("key") { type = NavType.StringType }),
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) { entry ->
                val key = entry.arguments?.getString("key") ?: "fiber"
                NutrientDetailScreen(
                    nutrientKey = key,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                "health",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                HealthConnectScreen(
                    viewModel = hcVm,
                    onRequestPermission = onRequestHealthPermission,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                "notif_settings",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                NotificationSettingsScreen(onBack = { navController.popBackStack() })
            }
            composable(
                "custom_foods",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                CustomFoodListScreen(
                    onBack = { navController.popBackStack() },
                    onAdd = { navController.navigate("custom_food_create") },
                    onEdit = { id -> navController.navigate("custom_food_edit/$id") }
                )
            }
            
            composable(
                "ingredient_defaults",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                IngredientDefaultsScreen(onBack = { navController.popBackStack() })
            }

            composable(
                route = "custom_food_create?barcode={barcode}",
                arguments = listOf(
                    navArgument("barcode") { type = NavType.StringType; nullable = true; defaultValue = null }
                ),
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) { entry ->
                CreateCustomFoodScreen(
                    onBack = { navController.popBackStack() },
                    prefillBarcode = entry.arguments?.getString("barcode")
                )
            }
            composable(
                route = "custom_food_edit/{id}",
                arguments = listOf(navArgument("id") { type = NavType.IntType }),
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) { backStackEntry ->
                val idArg = backStackEntry.arguments?.getInt("id")
                CreateCustomFoodScreen(
                    onBack = { navController.popBackStack() },
                    editId = idArg
                )
            }
            composable(
                "meal_templates",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                MealTemplateScreen(
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                "yazio_import",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                YazioImportScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = "food_scan?meal={meal}",
                arguments = listOf(
                    navArgument("meal") { type = NavType.StringType; nullable = true; defaultValue = null }
                ),
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) { backStackEntry ->
                val mealArg = backStackEntry.arguments?.getString("meal")
                    ?.let { runCatching { MealType.valueOf(it) }.getOrNull() }
                FoodScanScreen(
                    onNavigateBack = { navController.popBackStack() },
                    initialMeal = mealArg
                )
            }
            composable(
                "nutrition_label_scan?barcode={barcode}",
                arguments = listOf(
                    androidx.navigation.navArgument("barcode") {
                        type = androidx.navigation.NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                ),
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) { entry ->
                val bc = entry.arguments?.getString("barcode")
                NutritionLabelScanScreen(
                    onNavigateBack = { navController.popBackStack() },
                    barcode = bc
                )
            }
            composable(
                "shopping_list",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                ch.nutrisnap.app.ui.screens.shopping.ShoppingListScreen(onBack = { navController.popBackStack() })
            }
            composable(
                "supplements",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                ch.nutrisnap.app.ui.screens.supplements.SupplementsScreen(
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(
                "weight_log",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                ch.nutrisnap.app.ui.screens.weight.WeightLogScreen(onBack = { navController.popBackStack() })
            }
            composable(
                "crash_log",
                enterTransition = { pushEnter }, exitTransition = { pushExit },
                popEnterTransition = { popEnter }, popExitTransition = { popExit }
            ) {
                CrashLogScreen(onBack = { navController.popBackStack() })
            }
        }
    }
}

