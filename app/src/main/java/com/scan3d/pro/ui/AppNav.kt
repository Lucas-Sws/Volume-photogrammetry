package com.scan3d.pro.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.scan3d.pro.ui.capture.CaptureScreen
import com.scan3d.pro.ui.gallery.GalleryScreen
import com.scan3d.pro.ui.viewer.ViewerScreen

@Composable
fun AppNav() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "capture") {
        composable("capture") {
            CaptureScreen(
                onOpenGallery = { nav.navigate("gallery") },
                onScanDone = { id -> nav.navigate("viewer/$id") },
            )
        }
        composable("gallery") {
            GalleryScreen(
                onBack = { nav.popBackStack() },
                onOpen = { id -> nav.navigate("viewer/$id") },
            )
        }
        composable(
            route = "viewer/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            ViewerScreen(
                id = requireNotNull(entry.arguments?.getString("id")),
                onBack = { nav.popBackStack() },
            )
        }
    }
}
