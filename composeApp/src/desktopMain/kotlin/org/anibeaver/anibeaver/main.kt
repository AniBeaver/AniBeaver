package org.anibeaver.anibeaver

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.vinceglb.filekit.FileKit
import org.anibeaver.anibeaver.di.platformModule
import org.anibeaver.anibeaver.di.sharedModule
import org.koin.core.context.startKoin

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
fun main() {
    val contentScale = configureDesktopUiScale()

    startKoin {
        modules(sharedModule, platformModule)
    }

    FileKit.init(appId = "AniBeaver")

    application {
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