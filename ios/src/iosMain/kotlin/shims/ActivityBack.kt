@file:Suppress("PackageDirectoryMismatch")
package androidx.activity.compose

import androidx.compose.runtime.Composable

/** iPhone has no Back key; the same handler answers a swipe in from the left edge. */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = androidx.compose.ui.backhandler.BackHandler(enabled, onBack)
