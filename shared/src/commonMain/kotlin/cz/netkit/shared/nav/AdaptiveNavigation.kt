package cz.netkit.shared.nav

enum class NavigationPlacement { BOTTOM, RAIL, HIDDEN }

fun navigationPlacement(widthDp: Int, landscape: Boolean, activeTerminalVisible: Boolean): NavigationPlacement = when {
    landscape && activeTerminalVisible -> NavigationPlacement.HIDDEN
    widthDp >= 600 -> NavigationPlacement.RAIL
    else -> NavigationPlacement.BOTTOM
}

fun isShortWindow(heightDp: Int): Boolean = heightDp in 1..479

fun useTwoPanes(widthDp: Int, heightDp: Int): Boolean =
    widthDp >= 840 || (isShortWindow(heightDp) && widthDp > heightDp)
