package com.locudroids.app.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.locudroids.app.ai.Motion

/** Recibe de Google Play Services los cambios de actividad (empezó/terminó un viaje en vehículo o bicicleta). */
class ActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        Radio.start(context.applicationContext)
        for (event in result.transitionEvents) {
            val motion = when (event.activityType) {
                DetectedActivity.IN_VEHICLE -> Motion.VEHICLE
                DetectedActivity.ON_BICYCLE -> Motion.BICYCLE
                else -> continue
            }
            if (event.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER) {
                RideState.setMotion(context, motion)
            } else if (RideState.motion.value == motion) {
                RideState.setMotion(context, Motion.OTHER)
            }
        }
    }
}
