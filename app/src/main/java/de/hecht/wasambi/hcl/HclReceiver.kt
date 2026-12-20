/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.hcl

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.hecht.wasambi.SwitchService
import de.hecht.wasambi.wasambi

/** Adjusts the lights to the daylight from time to time while the app is in the background. */
class HclReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!SwitchService.start(context, refreshDaylight = true)) context.wasambi.hcl.scheduleRefresh()
    }
}
