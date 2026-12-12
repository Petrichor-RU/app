package nl.petrichor.app

import androidx.compose.ui.window.ComposeUIViewController

@Suppress("ktlint:standard:function-naming") // name is part of the Swift interop surface
fun ViewController() =
    ComposeUIViewController {
        App()
    }
