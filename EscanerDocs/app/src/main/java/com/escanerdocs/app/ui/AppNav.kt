package com.escanerdocs.app.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.escanerdocs.app.ui.screens.CameraScreen
import com.escanerdocs.app.ui.screens.CropSessionScreen
import com.escanerdocs.app.ui.screens.DocumentScreen
import com.escanerdocs.app.ui.screens.HomeScreen
import com.escanerdocs.app.ui.screens.RecropScreen

private object Routes {
    const val HOME = "home"
    const val CAMERA = "camera"
    const val CROP = "crop"
    const val DOC = "doc/{docId}?nuevo={nuevo}"
    const val RECROP = "recrop/{docId}/{pageId}"

    fun doc(id: String, justScanned: Boolean = false) = "doc/$id?nuevo=$justScanned"
    fun recrop(docId: String, pageId: String) = "recrop/$docId/$pageId"
}

@Composable
fun AppNavHost() {
    val nav = rememberNavController()

    NavHost(navController = nav, startDestination = Routes.HOME) {

        composable(Routes.HOME) {
            HomeScreen(
                onOpenDocument = { nav.navigate(Routes.doc(it)) },
                onScanCamera = { nav.navigate(Routes.CAMERA) },
                onImportedFromGallery = { nav.navigate(Routes.CROP) }
            )
        }

        composable(Routes.CAMERA) {
            CameraScreen(
                onDone = {
                    nav.navigate(Routes.CROP) {
                        popUpTo(Routes.CAMERA) { inclusive = true }
                    }
                },
                onCancel = { nav.popBackStack() }
            )
        }

        composable(Routes.CROP) {
            CropSessionScreen(
                onFinished = { docId ->
                    // Paso 2: revisar el resultado (filtro, intensidad, recorte) antes de compartir.
                    nav.navigate(Routes.doc(docId, justScanned = true)) {
                        popUpTo(Routes.HOME)
                    }
                },
                onCancel = { nav.popBackStack() }
            )
        }

        composable(
            Routes.DOC,
            arguments = listOf(
                navArgument("docId") { type = NavType.StringType },
                navArgument("nuevo") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            val docId = entry.arguments?.getString("docId") ?: return@composable
            val justScanned = entry.arguments?.getBoolean("nuevo") ?: false
            DocumentScreen(
                docId = docId,
                justScanned = justScanned,
                onBack = { nav.popBackStack() },
                onRecrop = { pageId -> nav.navigate(Routes.recrop(docId, pageId)) },
                onAddFromCamera = { nav.navigate(Routes.CAMERA) },
                onPagesImported = { nav.navigate(Routes.CROP) }
            )
        }

        composable(
            Routes.RECROP,
            arguments = listOf(
                navArgument("docId") { type = NavType.StringType },
                navArgument("pageId") { type = NavType.StringType }
            )
        ) { entry ->
            val docId = entry.arguments?.getString("docId") ?: return@composable
            val pageId = entry.arguments?.getString("pageId") ?: return@composable
            RecropScreen(docId = docId, pageId = pageId, onDone = { nav.popBackStack() })
        }
    }
}
