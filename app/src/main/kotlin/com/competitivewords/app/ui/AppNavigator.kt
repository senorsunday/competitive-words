package com.competitivewords.app.ui

import androidx.navigation.NavHostController

/**
 * Moves between the app's screens so that Back always leads somewhere new: a screen that is already open
 * is returned to, never stacked a second time, and Home is never popped.
 */
class AppNavigator(private val controller: NavHostController) {

    val currentRoute: String?
        get() = controller.currentBackStackEntry?.let { entry ->
            // "finished/{matchId}" is one screen for many games, so its route needs the game filled in.
            // Opening another game's replay replaces the one on screen.
            entry.arguments?.getString("matchId")?.let { "finished/$it" } ?: entry.destination.route
        }

    fun navigate(route: String) {
        if (currentRoute == route) return
        controller.navigate(route) {
            popUpTo(route) { inclusive = true }
        }
    }

    fun popBackStack(): Boolean = controller.previousBackStackEntry != null && controller.popBackStack()

    fun popBackStack(route: String, inclusive: Boolean): Boolean = controller.popBackStack(route, inclusive)
}
