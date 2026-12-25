package com.muhammedapps.connect

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * minSdk 26 olduğu için aşağıdaki API'ler cihazda her zaman vardır. Yansıma, projenin
 * yalnızca Ubuntu'daki android.jar (API 23) ile de derlenebilmesi içindir (android/build.sh).
 */
object Compat {
    const val IMPORTANCE_LOW = 2
    const val IMPORTANCE_HIGH = 4

    /** MediaStore.Downloads (API 29). */
    val downloads: Uri get() = Uri.parse("content://media/external/downloads")

    fun channel(manager: NotificationManager, id: String, name: String, importance: Int) {
        val type = Class.forName("android.app.NotificationChannel")
        val channel = type.getConstructor(String::class.java, CharSequence::class.java,
            Int::class.javaPrimitiveType).newInstance(id, name, importance)
        NotificationManager::class.java.getMethod("createNotificationChannel", type)
            .invoke(manager, channel)
    }

    fun builder(context: Context, channel: String): Notification.Builder =
        Notification.Builder::class.java.getConstructor(Context::class.java, String::class.java)
            .newInstance(context, channel)

    fun startForegroundService(context: Context, intent: Intent) {
        Context::class.java.getMethod("startForegroundService", Intent::class.java)
            .invoke(context, intent)
    }
}
