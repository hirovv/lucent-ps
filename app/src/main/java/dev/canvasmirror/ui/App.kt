package dev.canvasmirror.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import dev.canvasmirror.Link
import dev.canvasmirror.MirrorViewModel

@Composable
fun App(model: MirrorViewModel, onImmersive: (Boolean) -> Unit, onWideGamut: (Boolean) -> Unit) {
    val connecting = model.link == Link.Connecting && model.frame == null
    val outside = model.link is Link.Idle || connecting
    val wide = model.frame?.bitmap?.colorSpace?.isWideGamut == true
    LaunchedEffect(wide) { onWideGamut(wide) }
    BackHandler(enabled = connecting || !outside) { model.disconnect() }

    Box(Modifier.fillMaxSize().background(Look.Ground)) {
        if (outside) {
            LaunchedEffect(Unit) { onImmersive(false) }
            ConnectScreen(model, connecting)
        } else {
            MirrorScreen(model, onImmersive)
        }
    }
}
