package com.ruben.launcherruby.features.maps.navigation

object NavigationNotificationParser {
    fun parse(title: String?, text: String?, sub: String?, big: String?): NavigationState.State? =
        (parseResult(title, text, sub, big) as? NavigationParseResult.Success)?.state

    fun parseResult(title: String?, text: String?, sub: String?, big: String?): NavigationParseResult =
        NavigationNotificationTextParser.parseResult(NavigationNotificationProvider.MAPS, title, text, sub, big)
}
