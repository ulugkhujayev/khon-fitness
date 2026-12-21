package dev.mirzohidkhon.khonfitness.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MissingSessionNavTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController

    private fun open(start: String) {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = start) {
                composable(Routes.TODAY) {}
                composable(Routes.HISTORY) {}
                composable(Routes.PROGRAMS) {}
                composable(Routes.SETTINGS) {}
                composable("session/{id}") {}
                composable("review/{id}") {
                    LeaveIfSessionMissing(nav, "review/{id}", "gone", loaded = true, missing = true)
                }
            }
        }
    }

    @Test fun missingReviewReturnsDirectlyToTheNearestTab() {
        open(Routes.TODAY)
        val destinations = mutableListOf<String?>()
        compose.runOnIdle {
            nav.navigate(Routes.HISTORY)
            nav.navigate(Routes.PROGRAMS)
            nav.navigate(Routes.session("gone"))
            nav.navigate(Routes.review("gone"))
            nav.addOnDestinationChangedListener { _, destination, _ -> destinations.add(destination.route) }
        }
        compose.runOnIdle {
            assertEquals(listOf("review/{id}", Routes.PROGRAMS), destinations)
            assertEquals(Routes.HISTORY, nav.previousBackStackEntry?.destination?.route)
        }
    }

    @Test fun missingReviewWithoutATabOpensToday() {
        open(Routes.SETTINGS)
        compose.runOnIdle { nav.navigate(Routes.review("gone")) }
        compose.runOnIdle { assertEquals(Routes.TODAY, nav.currentDestination?.route) }
    }
}
