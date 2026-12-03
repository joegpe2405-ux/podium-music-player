package app.podium.update

import android.content.Intent
import android.net.Uri
import java.io.File

/** Installing a downloaded update (D-99). */
internal interface UpdateInstaller {
    fun allowed(): Boolean
    fun permissionPage(): Intent
    fun inspect(file: File): ApkCheck
    fun install(file: File)
}

internal enum class ApkCheck { UPDATE, OTHER_APP, NOT_NEWER, UNREADABLE }

internal enum class InstallOutcome { DONE, CANCELLED, FAILED }

/**
 * On Windows Podium never installs anything by itself: its releases are Android apps, and a Windows
 * build is installed from its own .msi. Every "install" is the release's page in the browser.
 */
internal class DesktopUpdateInstaller : UpdateInstaller {
    override fun allowed(): Boolean = false
    override fun permissionPage(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(UpdateCenter.RELEASES_PAGE))
    override fun inspect(file: File): ApkCheck = ApkCheck.OTHER_APP
    override fun install(file: File) {}
}
