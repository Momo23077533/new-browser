// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

/** Wire codes are persisted. Larger codes only tighten the policy. */
enum class VisionMode(val code: Int, val explicitThreshold: Float, val personThreshold: Float,
                      val faceThreshold: Float, val maleThreshold: Float) {
    OFF(0, 1f, 1f, 1f, 0f),
    LENIENT(1, .80f, .70f, .65f, .22f),
    BALANCED(2, .45f, .45f, .45f, .68f),
    STRICT(3, .18f, .24f, .27f, .94f);

    fun allow(signals: VisionSignals?): Boolean {
        if (this == OFF) return true
        if (signals == null || signals.explicit !in 0f..1f || signals.explicit >= explicitThreshold ||
            signals.maleScores.any { it !in 0f..1f || it < maleThreshold }) return false
        if (this == STRICT && signals.unresolved) return false
        return true
    }

    companion object {
        fun decode(code: Int) = requireNotNull(entries.find { it.code == code })
    }
}

/** Ephemeral detector output. Never associate a score with a person or store it in history. */
data class VisionSignals(val explicit: Float, val maleScores: List<Float>, val unresolved: Boolean)
