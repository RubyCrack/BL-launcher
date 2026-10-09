package com.ruben.launcherruby.features.maps.navigation

object WazeNavigationNotificationParser {
    fun parse(title: String?, text: String?, sub: String?, big: String?): NavigationState.State? =
        (parseResult(title, text, sub, big) as? NavigationParseResult.Success)?.state

    fun parseResult(title: String?, text: String?, sub: String?, big: String?): NavigationParseResult =
        NavigationNotificationTextParser.parseResult(NavigationNotificationProvider.WAZE, title, text, sub, big)
}
