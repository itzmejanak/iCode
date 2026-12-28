package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for `phone_package_ops` validation, self-protection, and mutating flags. */
class PhonePackageOpsTest {
    @Test fun `package validation rejects malformed names and blocks self-uninstall or self-force-stop`() {
        assertTrue(PhonePackageOpsRules.isValidPackageName("com.android.chrome"))
        assertFalse(PhonePackageOpsRules.isValidPackageName("com.bad;rm -rf /"))
        assertFalse(PhonePackageOpsRules.isValidPackageName(""))

        assertEquals(
            PhoneErrorCode.PERMISSION_DENIED,
            PhonePackageOpsRules.validate(PackageOpRequest(PackageOpAction.Uninstall, "dev.icode.mobile.debug"), "dev.icode.mobile.debug")!!.code,
        )
        assertEquals(
            PhoneErrorCode.PERMISSION_DENIED,
            PhonePackageOpsRules.validate(PackageOpRequest(PackageOpAction.ForceStop, "dev.icode.mobile.debug"), "dev.icode.mobile.debug")!!.code,
        )
        assertNull(PhonePackageOpsRules.validate(PackageOpRequest(PackageOpAction.Inspect, "com.android.chrome"), "dev.icode.mobile.debug"))
        assertEquals(
            PhoneErrorCode.UNSUPPORTED_TYPE,
            PhonePackageOpsRules.validate(PackageOpRequest(PackageOpAction.Install, apkPath = null), "dev.icode.mobile.debug")!!.code,
        )
    }

    @Test fun `destructive flags match expected actions`() {
        assertTrue(PackageOpAction.Install.isDestructiveOrMutating)
        assertTrue(PackageOpAction.Uninstall.isDestructiveOrMutating)
        assertTrue(PackageOpAction.ForceStop.isDestructiveOrMutating)
        assertFalse(PackageOpAction.Inspect.isDestructiveOrMutating)
        assertFalse(PackageOpAction.VerifyState.isDestructiveOrMutating)
    }
}
