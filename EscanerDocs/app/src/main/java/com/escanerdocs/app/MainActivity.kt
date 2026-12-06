package com.escanerdocs.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.escanerdocs.app.ui.AppNavHost
import com.escanerdocs.app.ui.theme.EscanerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EscanerTheme {
                AppNavHost()
            }
        }
    }
}
