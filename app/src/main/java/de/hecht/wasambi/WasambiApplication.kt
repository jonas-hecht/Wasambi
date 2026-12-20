/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.app.Application
import android.content.Context
import de.hecht.wasambi.hcl.HclController
import de.hecht.wasambi.schedule.ScheduleStore
import de.hecht.wasambi.widget.WidgetManager

class WasambiApplication : Application() {
    val networks by lazy { NetworkManager(this) }
    val schedules by lazy { ScheduleStore(this) }
    val widgets by lazy { WidgetManager(this, networks) }
    val hcl by lazy { HclController(this, networks) }

    override fun onCreate() {
        super.onCreate()
        // Android forgets the alarms of apps that were stopped by the user.
        schedules.setAlarm()
        widgets.start()
        hcl.start()
    }
}

val Context.wasambi: WasambiApplication
    get() = applicationContext as WasambiApplication
