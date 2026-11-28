package com.scan3d.pro.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Format {
    fun bytes(b: Long): String {
        if (b < 1024) return "$b o"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.getDefault(), "%.1f Ko", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.getDefault(), "%.1f Mo", mb)
        return String.format(Locale.getDefault(), "%.2f Go", mb / 1024.0)
    }

    fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

    fun date(ms: Long): String = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()).format(Date(ms))

    fun meters(v: Float): String = String.format(Locale.getDefault(), "%.2f", v)

    fun duration(sec: Int): String = String.format(Locale.getDefault(), "%02d:%02d", sec / 60, sec % 60)
}

fun Context.findActivity(): Activity {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    throw IllegalStateException("Aucune Activity dans le contexte")
}
