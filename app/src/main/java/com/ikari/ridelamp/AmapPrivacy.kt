package com.ikari.ridelamp

import android.content.Context
import com.amap.api.location.AMapLocationClient
import com.amap.api.navi.NaviSetting
import com.amap.api.services.core.ServiceSettings

object AmapPrivacy {
    fun agree(context: Context) {
        NaviSetting.updatePrivacyShow(context, true, true)
        NaviSetting.updatePrivacyAgree(context, true)
        ServiceSettings.updatePrivacyShow(context, true, true)
        ServiceSettings.updatePrivacyAgree(context, true)
        AMapLocationClient.updatePrivacyShow(context, true, true)
        AMapLocationClient.updatePrivacyAgree(context, true)
    }
}
