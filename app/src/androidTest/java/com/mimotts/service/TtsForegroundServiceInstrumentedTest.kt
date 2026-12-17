package com.mimotts.service

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TtsForegroundServiceInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun manifest_declaresSpecialUseForegroundServiceType() {
        val pm = context.packageManager
        val serviceInfo = pm.getServiceInfo(
            ComponentName(context, TtsForegroundService::class.java),
            PackageManager.GET_META_DATA
        )
        assertTrue(
            "前台服务类型应包含 SPECIAL_USE",
            serviceInfo.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE != 0
        )
    }
}
