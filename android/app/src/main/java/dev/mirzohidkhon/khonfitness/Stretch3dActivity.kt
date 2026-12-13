package dev.mirzohidkhon.khonfitness

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import dev.mirzohidkhon.khonfitness.ui.components.Figures
import dev.mirzohidkhon.khonfitness.ui.screens.Stretch3dScreen
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme

internal fun Context.openStretch3d(figure: String? = null, mirror: Boolean = false) {
    startActivity(Intent(this, Stretch3dActivity::class.java).putExtra("figure", figure).putExtra("mirror", mirror))
}

class Stretch3dActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        val figure = intent.getStringExtra("figure")?.takeIf { it in Figures.keys }
        val mirror = intent.getBooleanExtra("mirror", false)
        setContent {
            KhonTheme {
                Box(Modifier.fillMaxSize().background(K.Studio).safeDrawingPadding()) {
                    Stretch3dScreen(figure, mirror) { finish() }
                }
            }
        }
    }
}
