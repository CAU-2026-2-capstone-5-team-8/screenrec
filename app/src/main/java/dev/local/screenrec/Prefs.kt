package dev.local.screenrec

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    const val HIDE_SIM = "hideSim"

    fun sp(ctx: Context): SharedPreferences = ctx.getSharedPreferences("rec", Context.MODE_PRIVATE)

    fun mic(ctx: Context) = sp(ctx).getBoolean("mic", false)
    fun setMic(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("mic", on).apply()

    fun last(ctx: Context): String? = sp(ctx).getString("last", null)
    fun setLast(ctx: Context, text: String) = sp(ctx).edit().putString("last", text).apply()

    fun hideSim(ctx: Context) = sp(ctx).getBoolean(HIDE_SIM, false)
    fun setHideSim(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean(HIDE_SIM, on).apply()
}
