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
    const val DOC = "doc/{docId}?export={export}"
    const val RECROP = "recrop/{docId}/{pageId}"

    fun doc(id: String, export: Boolean = false) = "doc/$id?export=$export"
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
                    // Vuelve al documento (o lo abre) y muestra de una vez Guardar/Compartir.
                    nav.navigate(Routes.doc(docId, export = true)) {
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
                navArgument("export") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            val docId = entry.arguments?.getString("docId") ?: return@composable
            val export = entry.arguments?.getBoolean("export") ?: false
            DocumentScreen(
                docId = docId,
                openExport = export,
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
