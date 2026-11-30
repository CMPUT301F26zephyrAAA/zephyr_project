// AI Citation [AI-21-Bhav]
// OpenAI, Codex, 2026-11-29. Extracts the admin graph while reusing the role guard.
// See Bhav's entry in the team AI Documentation Google Doc.
// Registers administrator routes and screens with the shared role guard.
package com.example.zephyrcampsites

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.navigation

internal fun NavGraphBuilder.adminNavigation(
    navHostController: NavHostController,
    account: Account?,
    isAdmin: Boolean,
    ownerModeAvailable: Boolean,
    accountsModel: AccountsModel,
    accountsController: AccountsController,
    adminProfileView: AdminBrowseProfileView,
    campsiteModel: CampsiteModel,
    campsiteController: CampsiteController,
    adminContent: @Composable (@Composable () -> Unit) -> Unit,
    profileOverview: @Composable (Account) -> Unit,
    accountSettings: @Composable (Account) -> Unit,
    campsiteDetails: @Composable (Int) -> Unit,
    updateCurrentProfile: (Account) -> Unit,
    openCampsite: (Int) -> Unit,
    openRoleGraph: (String) -> Unit,
    onBack: () -> Unit
) {
    navigation(
        route = "mode/$ADMIN",
        startDestination = GeneralScreen.AdminMenu.route
    ) {
        composable(GeneralScreen.AdminMenu.route) {
            adminContent {
                RoleHomeMenu(
                    role = ADMIN,
                    isAdmin = isAdmin,
                    onNavigate = { route -> navHostController.navigate(route) },
                    onBack = onBack,
                    canSelectOwner = ownerModeAvailable,
                    onSwitchRole = { targetRole -> openRoleGraph(targetRole) }
                )
            }
        }

        composable(GeneralScreen.AdminBrowseCampsite.route) {
            adminContent {
                var ownerNames by remember { mutableStateOf(emptyMap<String, String>()) }
                DisposableEffect(accountsModel) {
                    val listener = accountsModel.observeAccounts(
                        onSuccess = { profiles -> ownerNames = profiles.associate { it.id to it.name } },
                        onError = { ownerNames = emptyMap() }
                    )
                    onDispose { listener.remove() }
                }
                AdminCampsiteListView(
                    ownerNames = ownerNames,
                    account = account,
                    campsites = campsiteModel.campsites,
                    isLoading = campsiteModel.isLoading,
                    errorMessage = campsiteModel.error?.message,
                    loadImage = { path, result ->
                        campsiteController.loadCampsiteImage(
                            path,
                            { result(it) },
                            { result(null) }
                        )
                    },
                    onCampsiteSelected = { campsite ->
                        val id = campsite.id.toIntOrNull()
                        if (id != null && id > 0 && id.toString() == campsite.id) {
                            openCampsite(id)
                        } else {
                            android.widget.Toast.makeText(navHostController.context, "Campsite details unavailable.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    onBack = onBack
                )
            }
        }

        composable(
            route = roleRoute(ADMIN, CampsiteScreens.DetailView.route),
            arguments = listOf(navArgument("id") { type = NavType.IntType })
        ) { entry ->
            val id = entry.arguments?.getInt("id") ?: return@composable
            adminContent { campsiteDetails(id) }
        }

        composable(GeneralScreen.AdminBrowseProfile.route) {
            adminContent {
                adminProfileView.AdminProfileListView(
                    account,
                    accountsModel,
                    registeredOwnerIds = campsiteModel.campsites
                        .mapTo(mutableSetOf()) { it.ownerID },
                    loadingCampsites = campsiteModel.isLoading,
                    campsiteLoadError = campsiteModel.error?.message,
                    onProfileSelected = { profile, fromOwners ->
                        navHostController.navigate(
                            GeneralScreen.AdminProfileDetail.createRoute(
                                profile.id, fromOwners,
                            )
                        )
                    },
                    onBack = onBack,
                    loadImage = { path, result ->
                        campsiteController.loadCampsiteImage(
                            path,
                            { result(it) },
                            { result(null) }
                        )
                    }
                )
            }
        }

        composable(
            route = GeneralScreen.AdminProfileDetail.route,
            arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("fromOwners") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            )
        ) { entry ->
            val profileId = entry.arguments?.getString("id")
                ?: return@composable

            adminContent {
                adminProfileView.AdminProfileDetailScreen(
                    account,
                    profileId,
                    accountsController,
                    onRemoved = onBack,
                    onBack = onBack,
                    showOwnerRemoval = entry.arguments?.getBoolean("fromOwners") == true &&
                        campsiteModel.campsites.any { it.ownerID == profileId },
                    loadImage = { path, result ->
                        campsiteController.loadCampsiteImage(
                            path,
                            { result(it) },
                            { result(null) }
                        )
                    }
                )
            }
        }

        composable(GeneralScreen.AdminBrowseImage.route) {
            adminContent {
                AdminBrowseImageView(
                    account,
                    accountsModel,
                    campsiteModel,
                    onRemove = AdminImageModerationModel::remove,
                    onBack = onBack,
                    loadImage = { path, result ->
                        campsiteController.loadCampsiteImage(
                            path,
                            { result(it) },
                            { result(null) }
                        )
                    }
                )
            }
        }

        composable(roleRoute(ADMIN, GeneralScreen.Profile.route)) {
            adminContent {
                account?.let { profileOverview(it) }
            }
        }

        composable(roleRoute(ADMIN, GeneralScreen.PersonalInformation.route)) {
            adminContent {
                account?.let { profileAccount ->
                    AccountsView().ProfileView(
                        account = profileAccount,
                        accountsController = accountsController,
                        onSaved = updateCurrentProfile,
                        onBack = onBack
                    )
                }
            }
        }

        composable(roleRoute(ADMIN, GeneralScreen.Policy.route)) {
            adminContent {
                PolicyView().PolicyAndGuidelinesView(onBack = onBack)
            }
        }

        // AI Citation [AI-47] Anthropic, Claude Code, administrator Settings route. See the AI Documentation.
        // My Profile links here for every role, so administrators need the route too.
        composable(roleRoute(ADMIN, GeneralScreen.Settings.route)) {
            adminContent {
                account?.let { accountSettings(it) }
            }
        }

        composable(GeneralScreen.NotificationLogs.route) {
            adminContent {
                account?.let { NotificationLogsScreen(it.id, onBack) }
            }
        }

        composable(GeneralScreen.MessageLogs.route) {
            adminContent {
                // AI Citation [AI-52] (Bhav Saluja)
                // OpenAI, Codex, November 28, 2026. Connected the verified admin route.
                // See Bhav's entry in the team's AI Documentation Google Doc.
                account?.let { MessageLogsScreen(it.id, onBack) }
            }
        }

        composable(GeneralScreen.MakeAdmin.route) {
            adminContent {
                account?.let { adminAccount ->
                    MakeAdminScreen(
                        currentAccountId = adminAccount.id,
                        accountsModel = accountsModel,
                        onBack = onBack,
                        loadImage = { path, result ->
                            campsiteController.loadCampsiteImage(
                                path, { result(it) }, { result(null) },
                            )
                        },
                    )
                }
            }
        }
    }
}
