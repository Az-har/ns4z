package com.pulsarnav.app.navigation

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.pulsarnav.app.BuildConfig
import java.security.MessageDigest
import java.util.Locale

object GoogleNavAvailability {

    fun isConfigured(): Boolean = BuildConfig.MAPS_API_KEY.isNotBlank()

    @Suppress("DEPRECATION")
    fun getSigningSha1(context: Context): String {
        return try {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val info = pkgInfo.signingInfo ?: return "Unavailable"
                val sigs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) {
                "Unavailable"
            } else {
                val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
                digest.joinToString(":") { b -> String.format(Locale.US, "%02X", b) }
            }
        } catch (_: Exception) {
            "Unavailable"
        }
    }

    fun buildSetupMessage(context: Context): String {
        val sha1 = getSigningSha1(context)
        return buildString {
            appendLine("Native Google Maps Navigation SDK is compiled into NS4Z and activates automatically when your own MAPS_API_KEY is supplied.")
            appendLine()
            appendLine("1. Create a Google Cloud project with Billing enabled and enable Navigation SDK for Android.")
            appendLine("2. Restrict your API key to:")
            appendLine("   • Package: ${context.packageName}")
            appendLine("   • SHA-1: $sha1")
            appendLine("3. Add MAPS_API_KEY=your_key to local.properties (local build) or GitHub repo Secrets (CI/Release).")
            appendLine()
            append("Until configured, NS4Z continues using Open TFT Map and external Google Maps / Waze notification sync.")
        }
    }
}
