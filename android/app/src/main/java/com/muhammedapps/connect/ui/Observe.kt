package com.muhammedapps.connect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.muhammedapps.connect.Connect

/** Servis durumu değişince çağıran bileşeni yeniden çizdirir. */
@Composable
fun observeConnect(): Int {
    var version by remember { mutableIntStateOf(Connect.version) }
    DisposableEffect(Unit) {
        val listener: () -> Unit = { version = Connect.version }
        Connect.listeners.add(listener)
        listener()
        onDispose { Connect.listeners.remove(listener) }
    }
    return version
}
