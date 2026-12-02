package cz.netkit.shared.nav

enum class NavigationPlacement { BOTTOM, RAIL, HIDDEN }

fun navigationPlacement(widthDp: Int, landscape: Boolean, activeTerminalVisible: Boolean): NavigationPlacement = when {
    landscape && activeTerminalVisible -> NavigationPlacement.HIDDEN
    widthDp >= 600 -> NavigationPlacement.RAIL
    else -> NavigationPlacement.BOTTOM
}
