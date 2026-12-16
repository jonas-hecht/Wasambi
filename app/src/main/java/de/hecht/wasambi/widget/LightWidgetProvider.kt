/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import de.hecht.wasambi.LightId
import de.hecht.wasambi.wasambi

/** A widget with a button for each light. */
class LightWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) {
            intent.getStringExtra(EXTRA_LIGHT)?.let { context.wasambi.widgets.toggle(LightId.parse(it)) }
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        // Android may stop the app as soon as the broadcast is finished.
        val result = goAsync()
        context.wasambi.widgets.update().invokeOnCompletion { result.finish() }
    }

    companion object {
        const val ACTION_TOGGLE = "de.hecht.wasambi.TOGGLE_LIGHT"
        const val EXTRA_LIGHT = "light"
    }
}
