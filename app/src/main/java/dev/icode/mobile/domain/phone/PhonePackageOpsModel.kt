package dev.icode.mobile.domain.phone

/** Supported actions for `phone_package_ops` (honest Android PackageInstaller / intent / optional Shizuku). */
enum class PackageOpAction(val id: String) {
    Inspect("inspect"),
    AppInfo("app_info"),
    Install("install"),
    Uninstall("uninstall"),
    VerifyState("verify_state"),
    ForceStop("force_stop"),
    ;

    val isDestructiveOrMutating: Boolean get() = this == Install || this == Uninstall || this == ForceStop

    companion object {
        fun fromId(raw: String): PackageOpAction? = entries.firstOrNull { it.id == raw.trim().lowercase() }
    }
}

/** Structured request backing `phone_package_ops`. */
data class PackageOpRequest(
    val action: PackageOpAction,
    val packageName: String? = null,
    val apkPath: String? = null,
    val expectedInstalled: Boolean? = null,
    val expectedVersionCode: Long? = null,
    val verify: Boolean = true,
)

/** Result returned by `PhonePackageOps.execute`. */
data class PackageOpResult(
    val action: PackageOpAction,
    val summary: String,
    val packageName: String? = null,
    val installed: Boolean? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val verified: Boolean = false,
    val note: String? = null,
) {
    fun format(): String = buildString {
        append(summary)
        packageName?.let { append("\npackage: ").append(it) }
        installed?.let { append("\ninstalled: ").append(it) }
        versionName?.let { append("\nversion_name: ").append(it) }
        versionCode?.let { append("\nversion_code: ").append(it) }
        append("\nverified: ").append(verified)
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM validation rules for `phone_package_ops`. */
object PhonePackageOpsRules {
    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9._]*$")

    fun isValidPackageName(raw: String?): Boolean = !raw.isNullOrBlank() && PACKAGE_REGEX.matches(raw.trim())

    fun validate(request: PackageOpRequest, ownPackage: String): PhoneStepOutcome.Error? = when (request.action) {
        PackageOpAction.Install ->
            if (request.apkPath.isNullOrBlank()) PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide apk_path for install", ControlLayer.Internal) else null
        PackageOpAction.Inspect, PackageOpAction.AppInfo, PackageOpAction.VerifyState ->
            if (!isValidPackageName(request.packageName)) PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide a valid package_name", ControlLayer.Internal) else null
        PackageOpAction.Uninstall -> when {
            !isValidPackageName(request.packageName) -> PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide a valid package_name", ControlLayer.Internal)
            request.packageName!!.trim() == ownPackage -> PhoneStepOutcome.Error(PhoneErrorCode.PERMISSION_DENIED, "Refusing to uninstall iCode ($ownPackage) itself", ControlLayer.Internal)
            else -> null
        }
        PackageOpAction.ForceStop -> when {
            !isValidPackageName(request.packageName) -> PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide a valid package_name", ControlLayer.Internal)
            request.packageName!!.trim() == ownPackage -> PhoneStepOutcome.Error(PhoneErrorCode.PERMISSION_DENIED, "Refusing to force-stop iCode ($ownPackage) itself", ControlLayer.Internal)
            else -> null
        }
    }
}
