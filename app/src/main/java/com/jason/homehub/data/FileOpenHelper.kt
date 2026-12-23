package com.jason.homehub.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

internal object FileOpenHelper {
    private const val APK_MIME = "application/vnd.android.package-archive"

    fun openOrInstallLocalFile(
        context: Context,
        file: File,
        displayName: String = file.name,
        explicitMime: String = "",
    ): Result<Unit> = runCatching {
        if (!file.exists() || file.length() <= 0L) error("文件不存在或为空")
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val lowerName = displayName.ifBlank { file.name }.lowercase(Locale.US)
        val isApk = lowerName.endsWith(".apk") || file.name.lowercase(Locale.US).endsWith(".apk")

        if (isApk) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settingsIntent) }
                error("请先开启「允许安装未知应用」后，再点一次安装")
            }
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            return@runCatching
        }

        val ext = lowerName.substringAfterLast('.', "")
        val mime = explicitMime.trim().ifBlank {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext).orEmpty()
        }.ifBlank { "*/*" }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(viewIntent, displayName.ifBlank { "打开文件" }).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
