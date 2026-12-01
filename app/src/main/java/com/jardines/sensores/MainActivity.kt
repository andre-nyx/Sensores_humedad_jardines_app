package com.jardines.sensores

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Yard
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.firebase.auth.FirebaseAuth
import com.jardines.sensores.ui.screens.AddEditSensorScreen
import com.jardines.sensores.ui.screens.AlertsScreen
import com.jardines.sensores.ui.screens.DashboardScreen
import com.jardines.sensores.ui.screens.SensorDetailScreen
import com.jardines.sensores.ui.screens.SettingsScreen
import com.jardines.sensores.ui.theme.DryWarningOrange
import com.jardines.sensores.ui.theme.GreenPrimary
import com.jardines.sensores.ui.theme.SensoresDeHumedadTheme
import com.jardines.sensores.utils.ArduinoBluetooth
import com.jardines.sensores.utils.NotificationHelper
import com.jardines.sensores.sync.SyncScheduler
import com.jardines.sensores.viewmodel.SensorViewModel

sealed class BottomNavItem(val route: String, val title: String, val icon: ImageVector) {
    object Inicio : BottomNavItem("dashboard", "Inicio", Icons.Default.Yard)
    object Alertas : BottomNavItem("alerts", "Alertas", Icons.Default.Notifications)
    object Ajustes : BottomNavItem("settings", "Ajustes", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {

    private val viewModel: SensorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ArduinoBluetooth.initialize(this)
        NotificationHelper.createNotificationChannel(this)

        setContent {
            SensoresDeHumedadTheme {
                // Compatibilidad de permisos Bluetooth en todas las versiones de Android (Paso 4)
                RequestBluetoothAndNotificationPermissions()

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var isLoggedIn by remember {
                        mutableStateOf(FirebaseAuth.getInstance().currentUser != null)
                    }

                    if (!isLoggedIn) {
                        LoginScreen(
                            onLoginSuccess = {
                                isLoggedIn = true
                                ArduinoBluetooth.connect()
                                SyncScheduler.enqueue(this@MainActivity)
                            }
                        )
                    } else {
                        MainAppNavHost(
                            viewModel = viewModel,
                            onLogout = {
                                FirebaseAuth.getInstance().signOut()
                                ArduinoBluetooth.setLowPowerMode(true)
                                isLoggedIn = false
                            }
                        )
                    }
                }
            }
        }
    }

    // Paso 3: Optimización de energía según ciclo de vida de la app
    override fun onStart() {
        super.onStart()
        ArduinoBluetooth.setLowPowerMode(false)
        if (FirebaseAuth.getInstance().currentUser != null) {
            ArduinoBluetooth.connect()
            SyncScheduler.enqueue(this)
        }
    }

    override fun onStop() {
        super.onStop()
        ArduinoBluetooth.setLowPowerMode(true)
    }
}

@Composable
fun RequestBluetoothAndNotificationPermissions() {
    val context = LocalContext.current

    val permissionsToRequest = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            results[Manifest.permission.BLUETOOTH_CONNECT] == true
        } else {
            results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        }
        if (btGranted && FirebaseAuth.getInstance().currentUser != null) {
            ArduinoBluetooth.connect()
        }
    }

    LaunchedEffect(Unit) {
        val missing = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            launcher.launch(missing.toTypedArray())
        } else if (FirebaseAuth.getInstance().currentUser != null) {
            ArduinoBluetooth.connect()
        }
    }
}

@Composable
fun MainAppNavHost(
    viewModel: SensorViewModel,
    onLogout: () -> Unit
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val summary by viewModel.uiSummary.collectAsState()

    val bottomNavItems = listOf(
        BottomNavItem.Inicio,
        BottomNavItem.Alertas,
        BottomNavItem.Ajustes
    )

    val showBottomBar = currentRoute in listOf(
        BottomNavItem.Inicio.route,
        BottomNavItem.Alertas.route,
        BottomNavItem.Ajustes.route
    )

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = GreenPrimary
                ) {
                    bottomNavItems.forEach { item ->
                        val selected = currentRoute == item.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                if (item == BottomNavItem.Alertas && summary.unreadAlertsCount > 0) {
                                    BadgedBox(
                                        badge = {
                                            Badge(containerColor = DryWarningOrange) {
                                                Text("${summary.unreadAlertsCount}")
                                            }
                                        }
                                    ) {
                                        Icon(imageVector = item.icon, contentDescription = item.title)
                                    }
                                } else {
                                    Icon(imageVector = item.icon, contentDescription = item.title)
                                }
                            },
                            label = { Text(item.title) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = GreenPrimary,
                                selectedTextColor = GreenPrimary,
                                indicatorColor = GreenPrimary.copy(alpha = 0.15f)
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = BottomNavItem.Inicio.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(BottomNavItem.Inicio.route) {
                DashboardScreen(
                    viewModel = viewModel,
                    onSensorClick = { sensorId ->
                        navController.navigate("sensorDetail/$sensorId")
                    },
                    onNavigateToAlerts = {
                        navController.navigate(BottomNavItem.Alertas.route)
                    },
                    onAddSensorClick = {
                        navController.navigate("addSensor")
                    }
                )
            }

            composable(
                route = "sensorDetail/{sensorId}",
                arguments = listOf(navArgument("sensorId") { type = NavType.StringType })
            ) { backStackEntry ->
                val sensorId = backStackEntry.arguments?.getString("sensorId") ?: ""
                SensorDetailScreen(
                    sensorId = sensorId,
                    viewModel = viewModel,
                    onBackClick = { navController.popBackStack() }
                )
            }

            composable(BottomNavItem.Alertas.route) {
                AlertsScreen(
                    viewModel = viewModel,
                    onBackClick = { navController.popBackStack() }
                )
            }

            composable("addSensor") {
                AddEditSensorScreen(
                    viewModel = viewModel,
                    onBackClick = { navController.popBackStack() }
                )
            }

            composable(BottomNavItem.Ajustes.route) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.weight(1f)) {
                        SettingsScreen(
                            onBackClick = { navController.popBackStack() }
                        )
                    }
                    OutlinedButton(
                        onClick = onLogout,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ExitToApp,
                            contentDescription = "Cerrar Sesión"
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Cerrar Sesión")
                    }
                }
            }
        }
    }
}