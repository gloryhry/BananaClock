package com.bananaclock.app.feature.lock

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LockPolicyStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("lock_policy", Context.MODE_PRIVATE)
    fun allowedPackages(): Set<String> = prefs.getStringSet(KEY_ALLOWED, emptySet()).orEmpty().toSet()
    fun setAllowedPackages(packages: Set<String>) { prefs.edit().putStringSet(KEY_ALLOWED, packages.toSet()).apply() }
    fun strictMode(): Boolean = prefs.getBoolean(KEY_STRICT, false)
    fun setStrictMode(enabled: Boolean) { prefs.edit().putBoolean(KEY_STRICT, enabled).apply() }
    companion object { private const val KEY_ALLOWED = "allowed_packages"; private const val KEY_STRICT = "strict_mode" }
}
