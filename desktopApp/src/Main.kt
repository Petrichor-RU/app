package nl.petrichor.app

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toPainter
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import java.net.URL
import javax.imageio.ImageIO

fun main() =
    application {
        val icon =
            remember {
                // app-icon.png is the app icon asset (white logo on the launcher green), also
                // used as the Linux desktop-entry icon via desktopApp/linux/petrichor.png and
                // as the web app icon via webApp/resources (app-icon.png + favicon.ico).
                val url: URL =
                    requireNotNull(Thread.currentThread().contextClassLoader.getResource("app-icon.png")) {
                        "app-icon.png missing from desktopApp resources"
                    }
                ImageIO.read(url).toPainter()
            }
        Window(onCloseRequest = ::exitApplication, title = "Petrichor", icon = icon) {
            App()
        }
    }
