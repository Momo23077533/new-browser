// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.Application
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

class RibatApp : Application() {
    // Only the launcher touches this lazy owner. Content processes never initialize a runtime.
    val browser by lazy {
        val settings = GeckoRuntimeSettings.Builder()
            .extensionsProcessEnabled(true)
            .aboutConfigEnabled(false)
            .build()
        Browser(this, GeckoRuntime.create(this, settings))
    }
}
