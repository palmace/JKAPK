/*
 * HIAI (Human Intelligence - Artificial Intelligence)
 * Copyright (C) 2026 palmace (https://github.com/palmace)
 *
 * Licensed under the GNU General Public License v3.0 or later.
 * See <https://www.gnu.org/licenses/>.
 */
package com.palmace.hiai

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class HiaiWindowExpandController(
    private val onToggleRequest: (HiaiExpandableTarget) -> Unit
) {
    fun attachHeaderGesture(headerView: View, target: HiaiExpandableTarget) {
        val detector = GestureDetector(
            headerView.context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    onToggleRequest(target)
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    if (e1 == null) return false
                    val dy = e2.y - e1.y
                    val dx = e2.x - e1.x
                    if (abs(dy) > 90f && abs(dy) > abs(dx) * 1.4f && abs(velocityY) > 400f) {
                        onToggleRequest(target)
                        return true
                    }
                    return false
                }
            }
        )

        headerView.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            false
        }
    }
}
