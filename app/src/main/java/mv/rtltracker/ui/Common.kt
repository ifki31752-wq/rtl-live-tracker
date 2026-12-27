package mv.rtltracker.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import mv.rtltracker.core.Route

fun routeColorInt(hex: String?): Int =
    runCatching { android.graphics.Color.parseColor(hex) }.getOrDefault(0xFF8B5CF6.toInt())

@Composable
fun RouteBadge(route: Route) {
    val color = Color(routeColorInt(route.colorHex))
    val dark = color.red * 0.299f + color.green * 0.587f + color.blue * 0.114f < 0.6f
    Box(
        Modifier.background(color, RoundedCornerShape(8.dp)).widthIn(min = 44.dp).padding(8.dp, 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            route.number,
            color = if (dark) Color.White else Color.Black,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Current time, ticking once a second while the screen is visible. */
@Composable
fun rememberNow(): State<Long> {
    val owner = LocalLifecycleOwner.current
    return produceState(System.currentTimeMillis(), owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }
}

fun ago(then: Long, now: Long): String {
    val s = ((now - then) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ago"
    }
}

fun metres(m: Double): String = if (m < 1000) "${m.toInt()} m" else "%.1f km".format(m / 1000)

/** Returns an action that asks for location permission if needed, then locates. */
@Composable
fun rememberLocateAction(vm: TransitViewModel, moveMap: Boolean): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            vm.locate(moveMap)
        } else {
            vm.showMessage(DENIED)
        }
    }
    return {
        launcher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }
}

const val DENIED = "Location permission is off. Allow it in app settings to use this."

fun openAppSettings(context: android.content.Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp),
    )
}
