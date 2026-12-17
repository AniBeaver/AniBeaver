package org.anibeaver.anibeaver

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.SettingsController
import org.anibeaver.anibeaver.db.desktopDatabaseFile
import org.anibeaver.anibeaver.di.platformModule
import org.anibeaver.anibeaver.di.sharedModule
import org.koin.core.context.startKoin

fun main() {
    val databaseFile = desktopDatabaseFile()
    val profileLock = tryAcquireDesktopProfile(databaseFile)
    if (profileLock == null) {
        System.err.println("AniBeaver is already running for this library: ${databaseFile.absolutePath}")
        return
    }

    profileLock.use {
        try {
            runDesktopApplication()
        } finally {
            // Keep the profile locked until the last accepted settings write finishes.
            runBlocking { SettingsController.shutdown() }
        }
    }
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
private fun runDesktopApplication() {
    configureDesktopWindowGeometry()
    val contentScale = configureDesktopUiScale()

    startKoin {
        modules(sharedModule, platformModule)
    }

    FileKit.init(appId = "AniBeaver")

    application(exitProcessOnExit = false) {
        val activityKiller: () -> Unit = {
            this.exitApplication()
        }
        Window(
            onCloseRequest = ::exitApplication,
            title = "AniBeaver",
        ) {
            CompositionLocalProvider(LocalDensity provides desktopContentDensity(LocalDensity.current, contentScale)) {
                App(activityKiller = activityKiller, windowSizeClass = calculateWindowSizeClass())
            }
        }
    }
}