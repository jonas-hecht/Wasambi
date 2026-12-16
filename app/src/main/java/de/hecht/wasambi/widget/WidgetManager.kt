/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.edit
import de.hecht.wasambi.LightId
import de.hecht.wasambi.MainActivity
import de.hecht.wasambi.NetworkManager
import de.hecht.wasambi.R
import de.hecht.wasambi.SwitchCommand
import de.hecht.wasambi.SwitchService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Keeps the home screen widgets up to date. They show the last state that we know of, because we
 * are usually not connected. Must only be used on the main thread.
 */
class WidgetManager(private val context: Context, private val networks: NetworkManager) {
    private val scope = MainScope()
    private val lastStates = context.getSharedPreferences("light_states", Context.MODE_PRIVATE)
    private val switching = mutableSetOf<LightId>()
    private val unreachable = mutableSetOf<LightId>()
    private var pendingUpdate: Job? = null

    /** Observes the lights as long as the app is running. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        scope.launch {
            networks.networks
                .flatMapLatest { networks ->
                    if (networks.isEmpty()) return@flatMapLatest flowOf(emptyMap())
                    combine(networks.map { it.state }) { states ->
                        // The state of lights that are offline is unknown.
                        networks.zip(states).flatMap { (network, state) ->
                            state.lights.map { LightId(network.address, it.id) to it.isOn.takeIf { _ -> it.online } }
                        }.toMap()
                    }
                }
                .distinctUntilChanged()
                .collect { lights ->
                    for ((light, isOn) in lights) {
                        if (isOn != null) saveState(light, isOn)
                    }
                    update()
                }
        }
    }

    fun toggle(light: LightId) {
        if (!switching.add(light)) return
        unreachable -= light
        update()
        if (!SwitchService.start(context, listOf(SwitchCommand(light, on = null)))) onSwitched(light, null)
    }

    /** @param isOn null if the light couldn't be reached */
    fun onSwitched(light: LightId, isOn: Boolean?) {
        switching -= light
        if (isOn != null) saveState(light, isOn) else unreachable += light
        update()
    }

    private fun saveState(light: LightId, isOn: Boolean) {
        unreachable -= light
        lastStates.edit { putBoolean(light.toString(), isOn) }
    }

    /** Draws all widgets. */
    fun update(): Job {
        pendingUpdate?.cancel()
        return scope.launch {
            val manager = AppWidgetManager.getInstance(context)
            val widgetIds = manager.getAppWidgetIds(ComponentName(context, LightWidgetProvider::class.java))
            if (widgetIds.isNotEmpty()) manager.updateAppWidget(widgetIds, createViews(networks.knownLights()))
        }.also { pendingUpdate = it }
    }

    private fun createViews(lights: List<Pair<LightId, String>>): RemoteViews {
        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        lights.sortedBy { (_, name) -> name.lowercase() }
            .forEach { (light, name) -> items.addItem(light.hashCode().toLong(), createButton(light, name)) }

        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // Each button adds its light to this intent, so it has to be mutable.
        val toggle = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, LightWidgetProvider::class.java).setAction(LightWidgetProvider.ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return RemoteViews(context.packageName, R.layout.widget).apply {
            setRemoteAdapter(R.id.widget_lights, items.build())
            setEmptyView(R.id.widget_lights, R.id.widget_empty)
            setPendingIntentTemplate(R.id.widget_lights, toggle)
            setOnClickPendingIntent(R.id.widget_empty, openApp)
        }
    }

    private fun createButton(light: LightId, name: String): RemoteViews {
        val isOn = lastStates.getBoolean(light.toString(), false)
        val status = when {
            light in switching -> R.string.switching
            light in unreachable -> R.string.not_reachable
            !lastStates.contains(light.toString()) -> R.string.unknown_state
            isOn -> R.string.on
            else -> R.string.off
        }
        val textColor = if (isOn) R.color.widget_on_text else R.color.widget_off_text
        return RemoteViews(context.packageName, R.layout.widget_light).apply {
            setTextViewText(R.id.widget_light_name, name)
            setTextViewText(R.id.widget_light_status, context.getString(status))
            setColor(R.id.widget_light_name, "setTextColor", textColor)
            setColor(R.id.widget_light_status, "setTextColor", textColor)
            setInt(
                R.id.widget_light,
                "setBackgroundResource",
                if (isOn) R.drawable.widget_light_on else R.drawable.widget_light_off,
            )
            setOnClickFillInIntent(
                R.id.widget_light,
                Intent().putExtra(LightWidgetProvider.EXTRA_LIGHT, light.toString()),
            )
        }
    }
}
